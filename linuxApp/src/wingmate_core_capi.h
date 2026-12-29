#pragma once

#ifdef __cplusplus
extern "C" {
#endif

#include <stdint.h>

typedef int (*wm_speak_system_fn)(const char* text, const char* voice_name, const char* language, double rate, double pitch, void* user_data);
typedef int (*wm_play_file_fn)(const char* path, void* user_data);
/* MP3 or WAV that is still arriving. Returns 1 when it plays, 0 when only finished files can be played,
   and -1 when the speech was stopped or replaced. */
typedef int (*wm_stream_audio_fn)(const char* data, int size, void* user_data);
typedef void (*wm_end_stream_fn)(int complete, void* user_data);
typedef void (*wm_enqueue_pause_fn)(int64_t duration_ms, void* user_data);
typedef void (*wm_simple_audio_fn)(void* user_data);
typedef int (*wm_query_audio_fn)(void* user_data);

void* wm_create(
    const char* data_directory,
    wm_speak_system_fn speak_system_fn,
    wm_play_file_fn play_file_fn,
    wm_stream_audio_fn stream_audio_fn,
    wm_end_stream_fn end_stream_fn,
    wm_enqueue_pause_fn enqueue_pause_fn,
    wm_simple_audio_fn pause_fn,
    wm_simple_audio_fn resume_fn,
    wm_simple_audio_fn stop_fn,
    wm_query_audio_fn is_playing_fn,
    wm_query_audio_fn is_paused_fn,
    void (*preload_failure_fn)(int failed, void* user_data),
    int (*decode_png)(const char*, int),
    void* user_data
);

char* wm_call_json(void* context, const char* method, const char* params_json);
void wm_cancel_network(void* context);
void wm_destroy(void* context);
void wm_string_free(char* value);

#ifdef __cplusplus
}
#endif
