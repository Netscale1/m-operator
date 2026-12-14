#ifndef MO_EXPORT_H
#define MO_EXPORT_H
#include <stdint.h>

/* The Android JNI bridge (../bridge.c) as a plain C API for the iOS build. Failures return NULL or -1. */
void *mo_export_open(const char *path, int width, int height);
/* One width*height ARGB frame (Android's int layout: BGRA bytes in memory). */
int mo_export_video(void *handle, const uint32_t *pixels);
/* Interleaved stereo float samples, at most 32768 frames per call. */
int mo_export_audio(void *handle, const float *pcm, int frames);
/* Flushes and writes the trailer when finish is nonzero; frees the encoder either way. */
int mo_export_close(void *handle, int finish);

#endif
