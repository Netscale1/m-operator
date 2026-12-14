#ifndef MO_FFMPEG_H
#define MO_FFMPEG_H
#include <stdint.h>

/* The Android JNI bridge (../bridge.c) as a plain C API for the iOS build. */
void *mo_aac_open(const uint8_t *config, int size);
/* Decodes one packet (NULL drains); returns interleaved float samples in *out (free with mo_free), or -1. */
int mo_aac_decode(void *handle, const uint8_t *packet, int size, float **out);
int mo_aac_sample_rate(void *handle);
int mo_aac_channels(void *handle);
void mo_aac_flush(void *handle);
void mo_aac_close(void *handle);
void mo_free(void *pointer);

void *mo_video_open(const uint8_t *config, int size, int width, int height);
/* Sends one Annex B packet (NULL drains); returns 0, or -1 on failure. */
int mo_video_send(void *handle, const uint8_t *packet, int size, int64_t time_us);
/* Writes width*height ARGB pixels; returns 1 for a frame, 0 when none is ready, -1 on failure. */
int mo_video_receive(void *handle, uint32_t *pixels);
int64_t mo_video_timestamp(void *handle);
void mo_video_close(void *handle);

#endif
