/*
 * Narrow C layer over libavformat/libavcodec for Collins.
 *
 * Rust never touches FFmpeg structs directly: field layouts change between FFmpeg releases, while this API
 * does not. All network and file access goes through the callbacks in cav_io, so libav never opens a socket
 * on its own and every request passes Collins' network policy.
 */
#ifndef COLLINS_CAV_H
#define COLLINS_CAV_H

#include <stdint.h>

#ifdef __cplusplus
extern "C" {
#endif

/* Result codes shared with Rust. */
#define CAV_OK 0
#define CAV_EOF 1
#define CAV_AGAIN 2
#define CAV_ERROR (-1)
#define CAV_INTERRUPTED (-2)
#define CAV_UNSUPPORTED (-3)

#define CAV_NO_PTS INT64_MIN

/* Seek "whence" value asking for the stream size, mirroring AVSEEK_SIZE. */
#define CAV_SEEK_SIZE 0x10000

/* Pixel layouts handed to the renderer. Anything else is converted to I420 inside cav. */
#define CAV_PIX_I420 1
#define CAV_PIX_NV12 2
#define CAV_PIX_RGBA 3


typedef struct cav_io {
    void *opaque;
    /* Opens a byte stream for url; returns an opaque stream or NULL. Used for the main input and HLS parts. */
    void *(*open)(void *opaque, const char *url);
    /* Reads up to size bytes: >0 bytes read, 0 end of stream, <0 error. */
    int (*read)(void *stream, uint8_t *buf, int size);
    /* fseek-like; whence may be CAV_SEEK_SIZE to query the total size (-1 if unknown). */
    int64_t (*seek)(void *stream, int64_t offset, int whence);
    void (*close)(void *stream);
    /* Non-zero aborts blocking demuxer work as soon as possible. */
    int (*interrupted)(void *opaque);
} cav_io;

typedef struct cav_input cav_input;
typedef struct cav_packet cav_packet;
typedef struct cav_vdec cav_vdec;
typedef struct cav_adec cav_adec;
typedef struct cav_frame cav_frame;

typedef struct cav_stream_info {
    int video_index;     /* -1 when absent */
    int audio_index;     /* -1 when absent */
    int width;
    int height;
    int64_t duration_us; /* 0 when unknown or live */
    double frame_rate;   /* 0 when unknown */
    int seekable;
    char video_codec[32]; /* libav codec name, empty without video */
} cav_stream_info;

typedef struct cav_frame_info {
    int pix_format;      /* CAV_PIX_* */
    int width;
    int height;
    int64_t pts_us;      /* CAV_NO_PTS when unknown */
    int full_range;      /* 1 for JPEG/full range, 0 for limited (studio) range */
    int bt709;           /* 1 for BT.709 primaries, 0 for BT.601 */
    const uint8_t *planes[3];
    int strides[3];
} cav_frame_info;

void cav_init(void);
const char *cav_version(void);

/*
 * io must outlive the input. format_name forces a demuxer ("hls") when the caller knows the format; NULL lets
 * libav probe. err receives a message on failure.
 */
int cav_input_open(const cav_io *io, const char *url, const char *format_name, cav_input **out, char *err, int err_len);
void cav_input_info(const cav_input *in, cav_stream_info *info);
/* Reads the next packet of any stream. On CAV_OK *out owns a packet to free with cav_packet_free. */
int cav_input_read(cav_input *in, cav_packet **out);
int cav_input_seek(cav_input *in, int64_t target_us);
void cav_input_close(cav_input *in);

int cav_packet_stream(const cav_packet *pkt);
int64_t cav_packet_pts_us(const cav_packet *pkt);
int cav_packet_is_key(const cav_packet *pkt);
int cav_packet_size(const cav_packet *pkt);
void cav_packet_free(cav_packet *pkt);

/*
 * Creates the platform's hardware decode device (D3D11VA, VideoToolbox or VAAPI). Creating one is slow
 * (hundreds of milliseconds), so callers create it once and share it between decoders. NULL when unavailable.
 */
void *cav_hw_device_create(void);
void cav_hw_device_release(void *device);

/* hw_device may be NULL for software decoding; *hw_used reports whether it was attached. */
int cav_vdec_open(const cav_input *in, int stream_index, void *hw_device, cav_vdec **out, int *hw_used, char *err, int err_len);
/* pkt may be NULL to drain. Does not take ownership of pkt. */
int cav_vdec_send(cav_vdec *dec, const cav_packet *pkt);
/* On CAV_OK *out owns a frame to free with cav_frame_free. */
int cav_vdec_receive(cav_vdec *dec, cav_frame **out);
void cav_vdec_flush(cav_vdec *dec);
void cav_vdec_close(cav_vdec *dec);

void cav_frame_info_get(const cav_frame *frame, cav_frame_info *info);
/*
 * Converts a decoded frame to RGBA (R, G, B, A bytes) of the given size, honouring its colour matrix and range.
 * Uses a scaler cached in dec, so call it from the decoder's thread. On CAV_OK *out owns the new frame.
 */
int cav_vdec_convert_rgba(cav_vdec *dec, const cav_frame *src, int width, int height, cav_frame **out);
void cav_frame_free(cav_frame *frame);

/* Output is interleaved signed 16-bit PCM at out_rate with out_channels (1 or 2). */
int cav_adec_open(const cav_input *in, int stream_index, int out_rate, int out_channels, cav_adec **out, char *err, int err_len);
int cav_adec_send(cav_adec *dec, const cav_packet *pkt);
/* On CAV_OK *samples points to *frames frames valid until the next call on dec. */
int cav_adec_receive(cav_adec *dec, const int16_t **samples, int *frames, int64_t *pts_us);
void cav_adec_flush(cav_adec *dec);
void cav_adec_close(cav_adec *dec);

#ifdef __cplusplus
}
#endif

#endif
