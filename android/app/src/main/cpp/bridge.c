// SPDX-License-Identifier: AGPL-3.0-only
// Most medzi aplikáciou PS5 Preklad a knižnicou Chiaki (Remote Play protokol).
// Pripojí sa k PS5 na pozadí, prijatý obraz dekóduje do Surface,
// z ktorého aplikácia číta titulky. Zvuk sa nespracúva – hra znie normálne z TV.

#include <jni.h>
#include <android/log.h>
#include <stdlib.h>
#include <string.h>
#include <stdio.h>
#include <pthread.h>
#include <time.h>

#include <chiaki/audio.h>

#include <chiaki/common.h>
#include <chiaki/log.h>
#include <chiaki/session.h>
#include <chiaki/regist.h>

#include <chiaki/streamconnection.h>
#include <chiaki/takion.h>
#include <chiaki/videoreceiver.h>

#include "video-decoder.h"

#define TAG "ChiakiBridge"
#define FN(name) Java_sk_ps5preklad_ChiakiNative_##name

static JavaVM *g_vm = NULL;
static int g_lib_init = 0;
static pthread_key_t g_env_key;
static pthread_once_t g_env_once = PTHREAD_ONCE_INIT;

static void detach_thread(void *env)
{
	if(g_vm)
		(*g_vm)->DetachCurrentThread(g_vm);
}

static void make_env_key(void)
{
	pthread_key_create(&g_env_key, detach_thread);
}

/** Pripojí vlákno k JVM natrvalo (odpojí sa samo pri ukončení vlákna). */
static JNIEnv *attach_persistent(void)
{
	JNIEnv *env = NULL;
	if((*g_vm)->GetEnv(g_vm, (void **)&env, JNI_VERSION_1_6) == JNI_OK)
		return env;
	pthread_once(&g_env_once, make_env_key);
	if((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != 0)
		return NULL;
	pthread_setspecific(g_env_key, env);
	return env;
}

JNIEXPORT jint JNI_OnLoad(JavaVM *vm, void *reserved)
{
	g_vm = vm;
	return JNI_VERSION_1_6;
}

/* Poškodený obraz (FEC zlyhalo) → požiadať PS5 o celý kľúčový snímok (IDR).
 * Posiela sa mimo vlákna Chiaki – z pravidelnej kontroly v aplikácii (requestIdr). */
static volatile int g_idr_wanted = 0;

static void log_cb(ChiakiLogLevel level, const char *msg, void *user)
{
	if(msg && (strncmp(msg, "FEC failed", 10) == 0 || strncmp(msg, "Failed to complete frame", 24) == 0))
		g_idr_wanted = 1;
	int prio = ANDROID_LOG_INFO;
	switch(level)
	{
		case CHIAKI_LOG_ERROR: prio = ANDROID_LOG_ERROR; break;
		case CHIAKI_LOG_WARNING: prio = ANDROID_LOG_WARN; break;
		case CHIAKI_LOG_DEBUG: prio = ANDROID_LOG_DEBUG; break;
		case CHIAKI_LOG_VERBOSE: prio = ANDROID_LOG_VERBOSE; break;
		default: break;
	}
	__android_log_print(prio, TAG, "%s", msg);
}

static ChiakiLog *new_log(void)
{
	ChiakiLog *log = calloc(1, sizeof(ChiakiLog));
	chiaki_log_init(log, CHIAKI_LOG_ALL & ~CHIAKI_LOG_VERBOSE, log_cb, NULL);
	return log;
}

static void ensure_lib(void)
{
	if(!g_lib_init)
	{
		chiaki_lib_init();
		g_lib_init = 1;
	}
}

static void hex(const uint8_t *buf, size_t len, char *out)
{
	static const char *d = "0123456789abcdef";
	for(size_t i = 0; i < len; i++)
	{
		out[i * 2] = d[buf[i] >> 4];
		out[i * 2 + 1] = d[buf[i] & 0xf];
	}
	out[len * 2] = '\0';
}

/* ---------------- Registrácia (spárovanie s PS5) ---------------- */

typedef struct
{
	pthread_mutex_t mutex;
	pthread_cond_t cond;
	int done;
	ChiakiRegistEventType type;
	ChiakiRegisteredHost host;
} RegistWait;

static void regist_cb(ChiakiRegistEvent *event, void *user)
{
	RegistWait *w = user;
	pthread_mutex_lock(&w->mutex);
	w->type = event->type;
	if(event->type == CHIAKI_REGIST_EVENT_TYPE_FINISHED_SUCCESS && event->registered_host)
		w->host = *event->registered_host;
	w->done = 1;
	pthread_cond_broadcast(&w->cond);
	pthread_mutex_unlock(&w->mutex);
}

/**
 * Vráti "OK|<regist_key hex>|<morning hex>|<nickname>" alebo "ERR|<správa>".
 */
JNIEXPORT jstring JNICALL FN(regist)(JNIEnv *env, jclass cls, jstring host_str, jbyteArray account_id, jint pin)
{
	ensure_lib();
	char result[512];
	if((*env)->GetArrayLength(env, account_id) != CHIAKI_PSN_ACCOUNT_ID_SIZE)
		return (*env)->NewStringUTF(env, "ERR|Neplatné PSN Account ID (musí mať 8 bajtov)");

	ChiakiLog *log = new_log();
	RegistWait w;
	memset(&w, 0, sizeof(w));
	pthread_mutex_init(&w.mutex, NULL);
	pthread_cond_init(&w.cond, NULL);

	ChiakiRegistInfo info;
	memset(&info, 0, sizeof(info));
	info.target = CHIAKI_TARGET_PS5_1;
	const char *host = (*env)->GetStringUTFChars(env, host_str, NULL);
	info.host = host;
	info.broadcast = false;
	info.psn_online_id = NULL;
	(*env)->GetByteArrayRegion(env, account_id, 0, CHIAKI_PSN_ACCOUNT_ID_SIZE, (jbyte *)info.psn_account_id);
	info.pin = (uint32_t)pin;

	ChiakiRegist regist;
	ChiakiErrorCode err = chiaki_regist_start(&regist, log, &info, regist_cb, &w);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		snprintf(result, sizeof(result), "ERR|Registráciu sa nepodarilo spustiť: %s", chiaki_error_string(err));
		(*env)->ReleaseStringUTFChars(env, host_str, host);
		free(log);
		return (*env)->NewStringUTF(env, result);
	}

	struct timespec deadline;
	clock_gettime(CLOCK_REALTIME, &deadline);
	deadline.tv_sec += 40;
	pthread_mutex_lock(&w.mutex);
	while(!w.done)
	{
		if(pthread_cond_timedwait(&w.cond, &w.mutex, &deadline) != 0)
			break;
	}
	int done = w.done;
	pthread_mutex_unlock(&w.mutex);

	if(!done)
		chiaki_regist_stop(&regist);
	chiaki_regist_fini(&regist);
	(*env)->ReleaseStringUTFChars(env, host_str, host);

	if(done && w.type == CHIAKI_REGIST_EVENT_TYPE_FINISHED_SUCCESS)
	{
		char key_hex[CHIAKI_SESSION_AUTH_SIZE * 2 + 1];
		char morning_hex[sizeof(w.host.rp_key) * 2 + 1];
		hex((const uint8_t *)w.host.rp_regist_key, CHIAKI_SESSION_AUTH_SIZE, key_hex);
		hex(w.host.rp_key, sizeof(w.host.rp_key), morning_hex);
		char nick[sizeof(w.host.server_nickname) + 1];
		memcpy(nick, w.host.server_nickname, sizeof(w.host.server_nickname));
		nick[sizeof(w.host.server_nickname)] = '\0';
		for(char *p = nick; *p; p++) if(*p == '|') *p = ' ';
		snprintf(result, sizeof(result), "OK|%s|%s|%s", key_hex, morning_hex, nick);
	}
	else if(!done)
		snprintf(result, sizeof(result), "ERR|PS5 neodpovedalo. Je zapnuté, na rovnakej sieti a je zobrazený kód?");
	else
		snprintf(result, sizeof(result), "ERR|Spárovanie zlyhalo. Skontroluj kód z PS5 a PSN Account ID.");

	pthread_mutex_destroy(&w.mutex);
	pthread_cond_destroy(&w.cond);
	free(log);
	return (*env)->NewStringUTF(env, result);
}

/* ---------------- Relácia (Remote Play stream) ---------------- */

typedef struct
{
	ChiakiLog *log;
	ChiakiSession session;
	AndroidChiakiVideoDecoder decoder;
	jobject listener;
	jmethodID on_connected;
	jmethodID on_quit;
	jmethodID on_pin;
	char *host;
	uint8_t *header;       // posledná hlavička videa (SPS/PPS) – po reštarte dekodéra ju pošleme znova
	size_t header_size;
	bool expect_header;
} Bridge;

static void send_idr(Bridge *b);

static JNIEnv *attach(int *did_attach)
{
	JNIEnv *env = NULL;
	*did_attach = 0;
	if((*g_vm)->GetEnv(g_vm, (void **)&env, JNI_VERSION_1_6) == JNI_EDETACHED)
	{
		if((*g_vm)->AttachCurrentThread(g_vm, &env, NULL) != 0)
			return NULL;
		*did_attach = 1;
	}
	return env;
}

static void event_cb(ChiakiEvent *event, void *user)
{
	Bridge *b = user;
	int did_attach;
	JNIEnv *env = attach(&did_attach);
	if(!env)
		return;
	switch(event->type)
	{
		case CHIAKI_EVENT_CONNECTED:
			(*env)->CallVoidMethod(env, b->listener, b->on_connected);
			break;
		case CHIAKI_EVENT_LOGIN_PIN_REQUEST:
			(*env)->CallVoidMethod(env, b->listener, b->on_pin, (jboolean)event->login_pin_request.pin_incorrect);
			break;
		case CHIAKI_EVENT_QUIT:
		{
			char msg[300];
			snprintf(msg, sizeof(msg), "%s%s%s", chiaki_quit_reason_string(event->quit.reason),
					event->quit.reason_str ? ": " : "", event->quit.reason_str ? event->quit.reason_str : "");
			jstring jmsg = (*env)->NewStringUTF(env, msg);
			(*env)->CallVoidMethod(env, b->listener, b->on_quit, (jint)event->quit.reason, jmsg);
			(*env)->DeleteLocalRef(env, jmsg);
			break;
		}
		default:
			break;
	}
	if((*env)->ExceptionCheck(env))
		(*env)->ExceptionClear(env);
	if(did_attach)
		(*g_vm)->DetachCurrentThread(g_vm);
}

/** Video z PS5 → dekodér. Prvý blok po zmene profilu je hlavička; tú si odložíme. */
static bool video_cb(uint8_t *buf, size_t buf_size, void *user)
{
	Bridge *b = user;
	if(b->expect_header)
	{
		b->expect_header = false;
		free(b->header);
		b->header = malloc(buf_size);
		if(b->header)
		{
			memcpy(b->header, buf, buf_size);
			b->header_size = buf_size;
		}
	}
	return android_chiaki_video_decoder_video_sample(buf, buf_size, &b->decoder);
}

static int unhex(const char *s, uint8_t *out, size_t len)
{
	for(size_t i = 0; i < len; i++)
	{
		unsigned int v;
		if(sscanf(s + i * 2, "%2x", &v) != 1)
			return 0;
		out[i] = (uint8_t)v;
	}
	return 1;
}

/**
 * Spustí reláciu. resolution: 720 alebo 1080. Vráti handle (0 = chyba).
 */
JNIEXPORT jlong JNICALL FN(sessionStart)(JNIEnv *env, jclass cls, jstring host_str, jstring regist_key_hex,
		jstring morning_hex, jint resolution, jobject surface, jobject listener)
{
	ensure_lib();
	Bridge *b = calloc(1, sizeof(Bridge));
	if(!b)
		return 0;
	b->log = new_log();

	ChiakiConnectInfo ci;
	memset(&ci, 0, sizeof(ci));
	ci.ps5 = true;
	const char *host = (*env)->GetStringUTFChars(env, host_str, NULL);
	b->host = strdup(host);
	(*env)->ReleaseStringUTFChars(env, host_str, host);
	ci.host = b->host;

	const char *kh = (*env)->GetStringUTFChars(env, regist_key_hex, NULL);
	const char *mh = (*env)->GetStringUTFChars(env, morning_hex, NULL);
	int ok = strlen(kh) == CHIAKI_SESSION_AUTH_SIZE * 2 && strlen(mh) == sizeof(ci.morning) * 2
		&& unhex(kh, (uint8_t *)ci.regist_key, CHIAKI_SESSION_AUTH_SIZE)
		&& unhex(mh, ci.morning, sizeof(ci.morning));
	(*env)->ReleaseStringUTFChars(env, regist_key_hex, kh);
	(*env)->ReleaseStringUTFChars(env, morning_hex, mh);
	if(!ok)
	{
		__android_log_print(ANDROID_LOG_ERROR, TAG, "Neplatný registračný kľúč");
		free(b->host); free(b->log); free(b);
		return 0;
	}

	if(resolution >= 1080)
	{
		chiaki_connect_video_profile_preset(&ci.video_profile, CHIAKI_VIDEO_RESOLUTION_PRESET_1080p, CHIAKI_VIDEO_FPS_PRESET_30);
		ci.video_profile.codec = CHIAKI_CODEC_H265;
		// Na čítanie titulkov stačí menší dátový tok – menej strát na Wi‑Fi.
		ci.video_profile.bitrate = 6000;
	}
	else
	{
		chiaki_connect_video_profile_preset(&ci.video_profile, CHIAKI_VIDEO_RESOLUTION_PRESET_720p, CHIAKI_VIDEO_FPS_PRESET_30);
		ci.video_profile.codec = CHIAKI_CODEC_H264;
		ci.video_profile.bitrate = 4000;
	}
	ci.video_profile_auto_downgrade = true;
	ci.enable_keyboard = false;
	ci.enable_dualsense = false;

	if(android_chiaki_video_decoder_init(&b->decoder, b->log, (int32_t)ci.video_profile.width,
			(int32_t)ci.video_profile.height, ci.video_profile.codec) != CHIAKI_ERR_SUCCESS)
	{
		free(b->host); free(b->log); free(b);
		return 0;
	}
	android_chiaki_video_decoder_set_surface(&b->decoder, env, surface);

	ChiakiErrorCode err = chiaki_session_init(&b->session, &ci, b->log);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		__android_log_print(ANDROID_LOG_ERROR, TAG, "chiaki_session_init: %s", chiaki_error_string(err));
		android_chiaki_video_decoder_fini(&b->decoder);
		free(b->host); free(b->log); free(b);
		return 0;
	}

	b->listener = (*env)->NewGlobalRef(env, listener);
	jclass lc = (*env)->GetObjectClass(env, listener);
	b->on_connected = (*env)->GetMethodID(env, lc, "onConnected", "()V");
	b->on_quit = (*env)->GetMethodID(env, lc, "onQuit", "(ILjava/lang/String;)V");
	b->on_pin = (*env)->GetMethodID(env, lc, "onLoginPinRequest", "(Z)V");

	chiaki_session_set_event_cb(&b->session, event_cb, b);
	b->expect_header = true;
	chiaki_session_set_video_sample_cb(&b->session, video_cb, b);
	err = chiaki_session_start(&b->session);
	if(err != CHIAKI_ERR_SUCCESS)
	{
		__android_log_print(ANDROID_LOG_ERROR, TAG, "chiaki_session_start: %s", chiaki_error_string(err));
		chiaki_session_fini(&b->session);
		android_chiaki_video_decoder_fini(&b->decoder);
		(*env)->DeleteGlobalRef(env, b->listener);
		free(b->host); free(b->log); free(b);
		return 0;
	}
	return (jlong)(intptr_t)b;
}

JNIEXPORT void JNICALL FN(sessionStop)(JNIEnv *env, jclass cls, jlong handle)
{
	Bridge *b = (Bridge *)(intptr_t)handle;
	if(!b)
		return;
	chiaki_session_stop(&b->session);
	chiaki_session_join(&b->session);
	chiaki_session_fini(&b->session);
	android_chiaki_video_decoder_fini(&b->decoder);
	(*env)->DeleteGlobalRef(env, b->listener);
	free(b->header);
	free(b->host);
	free(b->log);
	free(b);
}

/** Reštart zaseknutého dekodéra + požiadavka na nový celý snímok z PS5. */
JNIEXPORT void JNICALL FN(resetDecoder)(JNIEnv *env, jclass cls, jlong handle, jobject surface)
{
	Bridge *b = (Bridge *)(intptr_t)handle;
	if(!b)
		return;
	__android_log_print(ANDROID_LOG_WARN, TAG, "Reštartujem dekodér videa");
	android_chiaki_video_decoder_reset(&b->decoder, env, surface);
	if(b->header && b->header_size)
		android_chiaki_video_decoder_video_sample(b->header, b->header_size, &b->decoder);
	ChiakiVideoReceiver *vr = b->session.stream_connection.video_receiver;
	if(vr && vr->frame_index_cur >= 0)
	{
		ChiakiSeqNum16 start = (ChiakiSeqNum16)(vr->frame_index_prev_complete + 1);
		ChiakiSeqNum16 end = (ChiakiSeqNum16)vr->frame_index_cur;
		stream_connection_send_corrupt_frame(&b->session.stream_connection, start, end);
	}
	// nový dekodér potrebuje celý snímok – bez neho by obraz ostal čierny
	send_idr(b);
}

static long long now_ms(void)
{
	struct timespec ts;
	clock_gettime(CLOCK_MONOTONIC, &ts);
	return (long long)ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

static long long g_idr_last = 0;

/** Požiadavka na IDR snímok (TakionMessage{type = IDRREQUEST(25)} = bajty 08 19). */
static void send_idr(Bridge *b)
{
	uint8_t buf[2] = { 0x08, 25 };
	g_idr_last = now_ms();
	__android_log_print(ANDROID_LOG_INFO, TAG, "Žiadam PS5 o kľúčový snímok (IDR)");
	chiaki_takion_send_message_data(&b->session.stream_connection.takion, 1, 2, buf, sizeof(buf), NULL);
}

/** force = vždy (zamrznutý obraz); inak len ak bol hlásený poškodený obraz, najviac raz za 1,5 s. */
JNIEXPORT void JNICALL FN(requestIdr)(JNIEnv *env, jclass cls, jlong handle, jboolean force)
{
	Bridge *b = (Bridge *)(intptr_t)handle;
	if(!b)
		return;
	if(!force && !g_idr_wanted)
		return;
	if(now_ms() - g_idr_last < 1500)
		return;
	g_idr_wanted = 0;
	send_idr(b);
}

JNIEXPORT void JNICALL FN(setLoginPin)(JNIEnv *env, jclass cls, jlong handle, jstring pin_str)
{
	Bridge *b = (Bridge *)(intptr_t)handle;
	if(!b)
		return;
	const char *pin = (*env)->GetStringUTFChars(env, pin_str, NULL);
	chiaki_session_set_login_pin(&b->session, (const uint8_t *)pin, strlen(pin));
	(*env)->ReleaseStringUTFChars(env, pin_str, pin);
}
