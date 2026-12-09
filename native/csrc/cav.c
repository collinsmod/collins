#include "cav.h"

#include <errno.h>
#include <stdio.h>
#include <string.h>

#include <libavcodec/avcodec.h>
#include <libavformat/avformat.h>
#include <libavutil/avutil.h>
#include <libavutil/buffer.h>
#include <libavutil/cpu.h>
#include <libavutil/hwcontext.h>
#include <libavutil/pixdesc.h>
#include <libswresample/swresample.h>
#include <libswscale/swscale.h>

#define IO_BUFFER_SIZE (64 * 1024)
#define MAX_DECODE_THREADS 4

struct cav_input {
    AVFormatContext *fmt;
    AVIOContext *root_pb;
    const cav_io *io;
    int64_t start_us;
    cav_stream_info info;
};

struct cav_packet {
    AVPacket *pkt;
    AVRational time_base;
    int64_t start_us;
};

struct cav_frame {
    AVFrame *frame;
    int64_t pts_us;
};

struct cav_vdec {
    AVCodecContext *ctx;
    AVFrame *scratch;
    struct SwsContext *sws;
    struct SwsContext *sws_rgba;
    /* RGBA frames reuse a few fixed buffers: the GPU driver uploads from memory it has seen before much faster. */
    AVBufferPool *rgba_pool;
    int rgba_pool_size;
    enum AVPixelFormat hw_pix_fmt;
    int64_t start_us;
};

struct cav_adec {
    AVCodecContext *ctx;
    AVFrame *scratch;
    SwrContext *swr;
    int in_rate;
    int in_format;
    AVChannelLayout in_layout;
    int out_rate;
    int out_channels;
    int16_t *buffer;
    int buffer_frames;
    int64_t start_us;
};

/* One byte stream behind an AVIOContext. */
typedef struct io_stream {
    const cav_io *io;
    void *handle;
} io_stream;

static void set_error(char *err, int err_len, const char *prefix, int code) {
    if (!err || err_len <= 0) {
        return;
    }
    if (code == 0) {
        snprintf(err, (size_t) err_len, "%s", prefix);
        return;
    }
    char reason[128];
    av_strerror(code, reason, sizeof reason);
    snprintf(err, (size_t) err_len, "%s: %s", prefix, reason);
}

static int map_error(int code) {
    if (code == AVERROR_EOF) {
        return CAV_EOF;
    }
    if (code == AVERROR(EAGAIN)) {
        return CAV_AGAIN;
    }
    if (code == AVERROR_EXIT) {
        return CAV_INTERRUPTED;
    }
    return CAV_ERROR;
}

static int64_t to_us(int64_t ts, AVRational tb, int64_t start_us) {
    if (ts == AV_NOPTS_VALUE) {
        return CAV_NO_PTS;
    }
    return av_rescale_q(ts, tb, AV_TIME_BASE_Q) - start_us;
}

void cav_init(void) {
    av_log_set_level(AV_LOG_ERROR);
}

const char *cav_version(void) {
    return av_version_info();
}

/* ---------- custom I/O ---------- */

static int read_cb(void *opaque, uint8_t *buf, int size) {
    io_stream *s = opaque;
    int n = s->io->read(s->handle, buf, size);
    if (n > 0) {
        return n;
    }
    if (n == 0) {
        return AVERROR_EOF;
    }
    return s->io->interrupted(s->io->opaque) ? AVERROR_EXIT : AVERROR(EIO);
}

static int64_t seek_cb(void *opaque, int64_t offset, int whence) {
    io_stream *s = opaque;
    int64_t result = s->io->seek(s->handle, offset, whence & ~AVSEEK_FORCE);
    return result < 0 ? AVERROR(EIO) : result;
}

static AVIOContext *make_avio(const cav_io *io, void *handle) {
    io_stream *s = av_mallocz(sizeof *s);
    uint8_t *buffer = av_malloc(IO_BUFFER_SIZE);
    if (!s || !buffer) {
        av_free(s);
        av_free(buffer);
        io->close(handle);
        return NULL;
    }
    s->io = io;
    s->handle = handle;
    AVIOContext *pb = avio_alloc_context(buffer, IO_BUFFER_SIZE, 0, s, read_cb, NULL, seek_cb);
    if (!pb) {
        av_free(buffer);
        av_free(s);
        io->close(handle);
    }
    return pb;
}

static void free_avio(AVIOContext **pbp) {
    AVIOContext *pb = *pbp;
    if (!pb) {
        return;
    }
    io_stream *s = pb->opaque;
    if (s) {
        s->io->close(s->handle);
        av_free(s);
    }
    av_freep(&pb->buffer);
    avio_context_free(pbp);
}

static int io_open_cb(AVFormatContext *s, AVIOContext **pb, const char *url, int flags, AVDictionary **options) {
    (void) options;
    cav_input *in = s->opaque;
    if (flags & AVIO_FLAG_WRITE) {
        return AVERROR(EPERM);
    }
    void *handle = in->io->open(in->io->opaque, url);
    if (!handle) {
        return AVERROR(EIO);
    }
    *pb = make_avio(in->io, handle);
    return *pb ? 0 : AVERROR(ENOMEM);
}

static int io_close2_cb(AVFormatContext *s, AVIOContext *pb) {
    (void) s;
    free_avio(&pb);
    return 0;
}

static int interrupt_cb(void *opaque) {
    cav_input *in = opaque;
    return in->io->interrupted(in->io->opaque);
}

/* ---------- input ---------- */

int cav_input_open(const cav_io *io, const char *url, const char *format_name, cav_input **out, char *err, int err_len) {
    *out = NULL;
    cav_input *in = av_mallocz(sizeof *in);
    if (!in) {
        set_error(err, err_len, "out of memory", 0);
        return CAV_ERROR;
    }
    in->io = io;
    void *root = io->open(io->opaque, url);
    if (!root) {
        set_error(err, err_len, "could not open the media", 0);
        av_free(in);
        return io->interrupted(io->opaque) ? CAV_INTERRUPTED : CAV_ERROR;
    }
    in->root_pb = make_avio(io, root);
    AVFormatContext *fmt = avformat_alloc_context();
    if (!in->root_pb || !fmt) {
        set_error(err, err_len, "out of memory", 0);
        free_avio(&in->root_pb);
        avformat_free_context(fmt);
        av_free(in);
        return CAV_ERROR;
    }
    fmt->pb = in->root_pb;
    fmt->flags |= AVFMT_FLAG_CUSTOM_IO;
    fmt->opaque = in;
    fmt->io_open = io_open_cb;
    fmt->io_close2 = io_close2_cb;
    fmt->interrupt_callback.callback = interrupt_cb;
    fmt->interrupt_callback.opaque = in;

    AVDictionary *options = NULL;
    av_dict_set(&options, "probesize", "1048576", 0);
    av_dict_set(&options, "analyzeduration", "1500000", 0);
    av_dict_set(&options, "fpsprobesize", "8", 0);
    av_dict_set(&options, "max_streams", "32", 0);
    const AVInputFormat *forced = NULL;
    if (format_name && format_name[0]) {
        forced = av_find_input_format(format_name);
    }
    if (forced && strcmp(format_name, "hls") == 0) {
        /* Platform CDNs (VK, Twitch) serve playlists and segments without file extensions. */
        av_dict_set(&options, "allowed_extensions", "ALL", 0);
        av_dict_set(&options, "allowed_segment_extensions", "ALL", 0);
        av_dict_set(&options, "extension_picky", "0", 0);
    }
    int ret = avformat_open_input(&fmt, url, forced, &options);
    av_dict_free(&options);
    if (ret < 0) {
        /* avformat_open_input frees fmt but never a custom pb. */
        set_error(err, err_len, "unsupported or damaged media", ret);
        free_avio(&in->root_pb);
        av_free(in);
        return map_error(ret) == CAV_INTERRUPTED ? CAV_INTERRUPTED : CAV_ERROR;
    }
    in->fmt = fmt;
    ret = avformat_find_stream_info(fmt, NULL);
    if (ret < 0) {
        set_error(err, err_len, "could not read stream info", ret);
        int code = map_error(ret) == CAV_INTERRUPTED ? CAV_INTERRUPTED : CAV_ERROR;
        cav_input_close(in);
        return code;
    }
    in->start_us = fmt->start_time == AV_NOPTS_VALUE ? 0 : fmt->start_time;

    cav_stream_info *info = &in->info;
    info->video_index = av_find_best_stream(fmt, AVMEDIA_TYPE_VIDEO, -1, -1, NULL, 0);
    info->audio_index = av_find_best_stream(fmt, AVMEDIA_TYPE_AUDIO, -1, info->video_index, NULL, 0);
    if (info->video_index < 0) {
        info->video_index = -1;
    }
    if (info->audio_index < 0) {
        info->audio_index = -1;
    }
    for (unsigned i = 0; i < fmt->nb_streams; i++) {
        int wanted = (int) i == info->video_index || (int) i == info->audio_index;
        fmt->streams[i]->discard = wanted ? AVDISCARD_DEFAULT : AVDISCARD_ALL;
    }
    if (info->video_index >= 0) {
        AVStream *video = fmt->streams[info->video_index];
        info->width = video->codecpar->width;
        info->height = video->codecpar->height;
        AVRational rate = av_guess_frame_rate(fmt, video, NULL);
        info->frame_rate = rate.den > 0 ? av_q2d(rate) : 0;
        snprintf(info->video_codec, sizeof info->video_codec, "%s", avcodec_get_name(video->codecpar->codec_id));
    }
    info->duration_us = fmt->duration == AV_NOPTS_VALUE ? 0 : fmt->duration;
    info->seekable = info->duration_us > 0;
    *out = in;
    return CAV_OK;
}

void cav_input_info(const cav_input *in, cav_stream_info *info) {
    *info = in->info;
}

int cav_input_read(cav_input *in, cav_packet **out) {
    *out = NULL;
    AVPacket *pkt = av_packet_alloc();
    if (!pkt) {
        return CAV_ERROR;
    }
    int ret = av_read_frame(in->fmt, pkt);
    if (ret < 0) {
        av_packet_free(&pkt);
        return map_error(ret);
    }
    cav_packet *packet = av_mallocz(sizeof *packet);
    if (!packet) {
        av_packet_free(&pkt);
        return CAV_ERROR;
    }
    packet->pkt = pkt;
    packet->time_base = in->fmt->streams[pkt->stream_index]->time_base;
    packet->start_us = in->start_us;
    *out = packet;
    return CAV_OK;
}

int cav_input_seek(cav_input *in, int64_t target_us) {
    int64_t target = target_us + in->start_us;
    int ret = avformat_seek_file(in->fmt, -1, INT64_MIN, target, target, 0);
    if (ret < 0) {
        ret = avformat_seek_file(in->fmt, -1, INT64_MIN, target, INT64_MAX, 0);
    }
    return ret < 0 ? map_error(ret) : CAV_OK;
}

void cav_input_close(cav_input *in) {
    if (!in) {
        return;
    }
    if (in->fmt) {
        avformat_close_input(&in->fmt);
    }
    free_avio(&in->root_pb);
    av_free(in);
}

int cav_packet_stream(const cav_packet *pkt) {
    return pkt->pkt->stream_index;
}

int64_t cav_packet_pts_us(const cav_packet *pkt) {
    int64_t ts = pkt->pkt->pts != AV_NOPTS_VALUE ? pkt->pkt->pts : pkt->pkt->dts;
    return to_us(ts, pkt->time_base, pkt->start_us);
}

int cav_packet_is_key(const cav_packet *pkt) {
    return (pkt->pkt->flags & AV_PKT_FLAG_KEY) != 0;
}

int cav_packet_size(const cav_packet *pkt) {
    return pkt->pkt->size;
}

void cav_packet_free(cav_packet *pkt) {
    if (pkt) {
        av_packet_free(&pkt->pkt);
        av_free(pkt);
    }
}

/* ---------- video ---------- */

static enum AVPixelFormat pick_hw_format(AVCodecContext *ctx, const enum AVPixelFormat *formats) {
    cav_vdec *dec = ctx->opaque;
    for (const enum AVPixelFormat *p = formats; *p != AV_PIX_FMT_NONE; p++) {
        if (*p == dec->hw_pix_fmt) {
            return *p;
        }
    }
    /* The hardware path is not offered for this stream; take the first software format. */
    for (const enum AVPixelFormat *p = formats; *p != AV_PIX_FMT_NONE; p++) {
        const AVPixFmtDescriptor *desc = av_pix_fmt_desc_get(*p);
        if (desc && !(desc->flags & AV_PIX_FMT_FLAG_HWACCEL)) {
            return *p;
        }
    }
    return AV_PIX_FMT_NONE;
}

static const enum AVHWDeviceType HW_TYPES[] = {
#if defined(_WIN32)
    AV_HWDEVICE_TYPE_D3D11VA,
    AV_HWDEVICE_TYPE_DXVA2,
#elif defined(__APPLE__)
    AV_HWDEVICE_TYPE_VIDEOTOOLBOX,
#else
    AV_HWDEVICE_TYPE_VAAPI,
    AV_HWDEVICE_TYPE_CUDA,
#endif
    AV_HWDEVICE_TYPE_NONE,
};

void *cav_hw_device_create(void) {
    for (int t = 0; HW_TYPES[t] != AV_HWDEVICE_TYPE_NONE; t++) {
        AVBufferRef *device = NULL;
        if (av_hwdevice_ctx_create(&device, HW_TYPES[t], NULL, NULL, 0) >= 0) {
            return device;
        }
    }
    return NULL;
}

void cav_hw_device_release(void *device) {
    AVBufferRef *ref = device;
    av_buffer_unref(&ref);
}

static int attach_hw(cav_vdec *dec, const AVCodec *codec, AVBufferRef *device) {
    enum AVHWDeviceType type = ((AVHWDeviceContext *) device->data)->type;
    for (int i = 0;; i++) {
        const AVCodecHWConfig *config = avcodec_get_hw_config(codec, i);
        if (!config) {
            return 0;
        }
        if ((config->methods & AV_CODEC_HW_CONFIG_METHOD_HW_DEVICE_CTX) && config->device_type == type) {
            dec->ctx->hw_device_ctx = av_buffer_ref(device);
            if (!dec->ctx->hw_device_ctx) {
                return 0;
            }
            dec->hw_pix_fmt = config->pix_fmt;
            dec->ctx->get_format = pick_hw_format;
            return 1;
        }
    }
}

static int open_video_context(cav_vdec *dec, const AVStream *stream, const AVCodec *codec, AVBufferRef *device, int *hw_used) {
    dec->ctx = avcodec_alloc_context3(codec);
    if (!dec->ctx) {
        return AVERROR(ENOMEM);
    }
    int ret = avcodec_parameters_to_context(dec->ctx, stream->codecpar);
    if (ret < 0) {
        return ret;
    }
    dec->ctx->pkt_timebase = stream->time_base;
    dec->ctx->opaque = dec;
    dec->hw_pix_fmt = AV_PIX_FMT_NONE;
    *hw_used = device != NULL && attach_hw(dec, codec, device);
    int cpus = av_cpu_count();
    dec->ctx->thread_count = *hw_used ? 1 : (cpus < MAX_DECODE_THREADS ? cpus : MAX_DECODE_THREADS);
    return avcodec_open2(dec->ctx, codec, NULL);
}

int cav_vdec_open(const cav_input *in, int stream_index, void *hw_device, cav_vdec **out, int *hw_used, char *err, int err_len) {
    *out = NULL;
    *hw_used = 0;
    if (stream_index < 0 || (unsigned) stream_index >= in->fmt->nb_streams) {
        set_error(err, err_len, "no video stream", 0);
        return CAV_ERROR;
    }
    const AVStream *stream = in->fmt->streams[stream_index];
    const AVCodec *codec = avcodec_find_decoder(stream->codecpar->codec_id);
    if (!codec) {
        set_error(err, err_len, "video codec not supported", 0);
        return CAV_UNSUPPORTED;
    }
    cav_vdec *dec = av_mallocz(sizeof *dec);
    if (!dec) {
        return CAV_ERROR;
    }
    dec->start_us = in->start_us;
    int ret = open_video_context(dec, stream, codec, hw_device, hw_used);
    if (ret < 0 && *hw_used) {
        avcodec_free_context(&dec->ctx);
        ret = open_video_context(dec, stream, codec, NULL, hw_used);
    }
    dec->scratch = av_frame_alloc();
    if (ret < 0 || !dec->scratch) {
        set_error(err, err_len, "could not open the video decoder", ret);
        cav_vdec_close(dec);
        return CAV_ERROR;
    }
    *out = dec;
    return CAV_OK;
}

int cav_vdec_send(cav_vdec *dec, const cav_packet *pkt) {
    int ret = avcodec_send_packet(dec->ctx, pkt ? pkt->pkt : NULL);
    return ret < 0 ? map_error(ret) : CAV_OK;
}

static int is_direct_format(int format) {
    return format == AV_PIX_FMT_YUV420P || format == AV_PIX_FMT_YUVJ420P || format == AV_PIX_FMT_NV12;
}

static AVFrame *convert_to_i420(cav_vdec *dec, AVFrame *src) {
    AVFrame *dst = av_frame_alloc();
    if (!dst) {
        return NULL;
    }
    dst->format = AV_PIX_FMT_YUV420P;
    dst->width = src->width;
    dst->height = src->height;
    dst->color_range = src->color_range;
    dst->colorspace = src->colorspace;
    if (av_frame_get_buffer(dst, 32) < 0) {
        av_frame_free(&dst);
        return NULL;
    }
    dec->sws = sws_getCachedContext(dec->sws, src->width, src->height, (enum AVPixelFormat) src->format,
                                    dst->width, dst->height, AV_PIX_FMT_YUV420P, SWS_BILINEAR, NULL, NULL, NULL);
    if (!dec->sws) {
        av_frame_free(&dst);
        return NULL;
    }
    sws_scale(dec->sws, (const uint8_t *const *) src->data, src->linesize, 0, src->height, dst->data, dst->linesize);
    dst->best_effort_timestamp = src->best_effort_timestamp;
    return dst;
}

int cav_vdec_receive(cav_vdec *dec, cav_frame **out) {
    *out = NULL;
    int ret = avcodec_receive_frame(dec->ctx, dec->scratch);
    if (ret < 0) {
        return map_error(ret);
    }
    int64_t pts = dec->scratch->best_effort_timestamp;
    AVFrame *frame = av_frame_alloc();
    if (!frame) {
        av_frame_unref(dec->scratch);
        return CAV_ERROR;
    }
    if (dec->hw_pix_fmt != AV_PIX_FMT_NONE && dec->scratch->format == dec->hw_pix_fmt) {
        ret = av_hwframe_transfer_data(frame, dec->scratch, 0);
        frame->color_range = dec->scratch->color_range;
        frame->colorspace = dec->scratch->colorspace;
        av_frame_unref(dec->scratch);
        if (ret < 0) {
            av_frame_free(&frame);
            return CAV_ERROR;
        }
    } else {
        av_frame_move_ref(frame, dec->scratch);
    }
    if (!is_direct_format(frame->format)) {
        AVFrame *converted = convert_to_i420(dec, frame);
        av_frame_free(&frame);
        if (!converted) {
            return CAV_ERROR;
        }
        frame = converted;
    }
    cav_frame *result = av_mallocz(sizeof *result);
    if (!result) {
        av_frame_free(&frame);
        return CAV_ERROR;
    }
    result->frame = frame;
    result->pts_us = to_us(pts, dec->ctx->pkt_timebase, dec->start_us);
    *out = result;
    return CAV_OK;
}

void cav_vdec_flush(cav_vdec *dec) {
    avcodec_flush_buffers(dec->ctx);
}

void cav_vdec_close(cav_vdec *dec) {
    if (!dec) {
        return;
    }
    av_frame_free(&dec->scratch);
    sws_freeContext(dec->sws);
    sws_freeContext(dec->sws_rgba);
    av_buffer_pool_uninit(&dec->rgba_pool);
    avcodec_free_context(&dec->ctx);
    av_free(dec);
}

int cav_vdec_convert_rgba(cav_vdec *dec, const cav_frame *src, int width, int height, cav_frame **out) {
    *out = NULL;
    const AVFrame *in = src->frame;
    if (width <= 0 || height <= 0) {
        return CAV_ERROR;
    }
    AVFrame *dst = av_frame_alloc();
    if (!dst) {
        return CAV_ERROR;
    }
    dst->format = AV_PIX_FMT_RGBA;
    dst->width = width;
    dst->height = height;
    int size = width * 4 * height;
    if (!dec->rgba_pool || dec->rgba_pool_size != size) {
        /* Frames still holding buffers of the old size keep that pool alive until they are freed. */
        av_buffer_pool_uninit(&dec->rgba_pool);
        dec->rgba_pool = av_buffer_pool_init(size, av_buffer_alloc);
        dec->rgba_pool_size = size;
    }
    dst->buf[0] = dec->rgba_pool ? av_buffer_pool_get(dec->rgba_pool) : NULL;
    if (!dst->buf[0]) {
        av_frame_free(&dst);
        return CAV_ERROR;
    }
    dst->data[0] = dst->buf[0]->data;
    dst->linesize[0] = width * 4;
    dec->sws_rgba = sws_getCachedContext(dec->sws_rgba, in->width, in->height, (enum AVPixelFormat) in->format,
                                         width, height, AV_PIX_FMT_RGBA, SWS_BILINEAR, NULL, NULL, NULL);
    if (!dec->sws_rgba) {
        av_frame_free(&dst);
        return CAV_ERROR;
    }
    int full_range = in->color_range == AVCOL_RANGE_JPEG || in->format == AV_PIX_FMT_YUVJ420P;
    int bt709 = in->colorspace == AVCOL_SPC_BT709 || (in->colorspace == AVCOL_SPC_UNSPECIFIED && in->height >= 720);
    sws_setColorspaceDetails(dec->sws_rgba, sws_getCoefficients(bt709 ? SWS_CS_ITU709 : SWS_CS_ITU601), full_range,
                             sws_getCoefficients(SWS_CS_DEFAULT), 1, 0, 1 << 16, 1 << 16);
    sws_scale(dec->sws_rgba, (const uint8_t *const *) in->data, in->linesize, 0, in->height, dst->data, dst->linesize);
    cav_frame *result = av_mallocz(sizeof *result);
    if (!result) {
        av_frame_free(&dst);
        return CAV_ERROR;
    }
    result->frame = dst;
    result->pts_us = src->pts_us;
    *out = result;
    return CAV_OK;
}

void cav_frame_info_get(const cav_frame *frame, cav_frame_info *info) {
    const AVFrame *f = frame->frame;
    memset(info, 0, sizeof *info);
    info->pix_format = f->format == AV_PIX_FMT_NV12 ? CAV_PIX_NV12 : f->format == AV_PIX_FMT_RGBA ? CAV_PIX_RGBA : CAV_PIX_I420;
    info->width = f->width;
    info->height = f->height;
    info->pts_us = frame->pts_us;
    info->full_range = f->color_range == AVCOL_RANGE_JPEG || f->format == AV_PIX_FMT_YUVJ420P;
    info->bt709 = f->colorspace == AVCOL_SPC_BT709 || (f->colorspace == AVCOL_SPC_UNSPECIFIED && f->height >= 720);
    int planes = info->pix_format == CAV_PIX_RGBA ? 1 : info->pix_format == CAV_PIX_NV12 ? 2 : 3;
    for (int i = 0; i < planes; i++) {
        info->planes[i] = f->data[i];
        info->strides[i] = f->linesize[i];
    }
}

void cav_frame_free(cav_frame *frame) {
    if (frame) {
        av_frame_free(&frame->frame);
        av_free(frame);
    }
}

/* ---------- audio ---------- */

int cav_adec_open(const cav_input *in, int stream_index, int out_rate, int out_channels, cav_adec **out, char *err, int err_len) {
    *out = NULL;
    if (stream_index < 0 || (unsigned) stream_index >= in->fmt->nb_streams || out_channels < 1 || out_channels > 2) {
        set_error(err, err_len, "no audio stream", 0);
        return CAV_ERROR;
    }
    const AVStream *stream = in->fmt->streams[stream_index];
    const AVCodec *codec = avcodec_find_decoder(stream->codecpar->codec_id);
    if (!codec) {
        set_error(err, err_len, "audio codec not supported", 0);
        return CAV_UNSUPPORTED;
    }
    cav_adec *dec = av_mallocz(sizeof *dec);
    if (!dec) {
        return CAV_ERROR;
    }
    dec->start_us = in->start_us;
    dec->out_rate = out_rate;
    dec->out_channels = out_channels;
    dec->ctx = avcodec_alloc_context3(codec);
    dec->scratch = av_frame_alloc();
    int ret = dec->ctx && dec->scratch ? avcodec_parameters_to_context(dec->ctx, stream->codecpar) : AVERROR(ENOMEM);
    if (ret >= 0) {
        dec->ctx->pkt_timebase = stream->time_base;
        ret = avcodec_open2(dec->ctx, codec, NULL);
    }
    if (ret < 0) {
        set_error(err, err_len, "could not open the audio decoder", ret);
        cav_adec_close(dec);
        return CAV_ERROR;
    }
    *out = dec;
    return CAV_OK;
}

int cav_adec_send(cav_adec *dec, const cav_packet *pkt) {
    int ret = avcodec_send_packet(dec->ctx, pkt ? pkt->pkt : NULL);
    return ret < 0 ? map_error(ret) : CAV_OK;
}

static int ensure_resampler(cav_adec *dec, const AVFrame *frame) {
    int same = dec->swr && dec->in_rate == frame->sample_rate && dec->in_format == frame->format
               && av_channel_layout_compare(&dec->in_layout, &frame->ch_layout) == 0;
    if (same) {
        return 0;
    }
    swr_free(&dec->swr);
    av_channel_layout_uninit(&dec->in_layout);
    AVChannelLayout out_layout;
    av_channel_layout_default(&out_layout, dec->out_channels);
    int ret = swr_alloc_set_opts2(&dec->swr, &out_layout, AV_SAMPLE_FMT_S16, dec->out_rate,
                                  &frame->ch_layout, (enum AVSampleFormat) frame->format, frame->sample_rate, 0, NULL);
    av_channel_layout_uninit(&out_layout);
    if (ret < 0 || (ret = swr_init(dec->swr)) < 0) {
        swr_free(&dec->swr);
        return ret;
    }
    dec->in_rate = frame->sample_rate;
    dec->in_format = frame->format;
    return av_channel_layout_copy(&dec->in_layout, &frame->ch_layout);
}

int cav_adec_receive(cav_adec *dec, const int16_t **samples, int *frames, int64_t *pts_us) {
    *samples = NULL;
    *frames = 0;
    int ret = avcodec_receive_frame(dec->ctx, dec->scratch);
    if (ret < 0) {
        return map_error(ret);
    }
    AVFrame *frame = dec->scratch;
    *pts_us = to_us(frame->best_effort_timestamp, dec->ctx->pkt_timebase, dec->start_us);
    if (ensure_resampler(dec, frame) < 0) {
        av_frame_unref(frame);
        return CAV_ERROR;
    }
    int capacity = swr_get_out_samples(dec->swr, frame->nb_samples);
    if (capacity > dec->buffer_frames) {
        int16_t *grown = av_realloc_array(dec->buffer, (size_t) capacity, sizeof(int16_t) * (size_t) dec->out_channels);
        if (!grown) {
            av_frame_unref(frame);
            return CAV_ERROR;
        }
        dec->buffer = grown;
        dec->buffer_frames = capacity;
    }
    uint8_t *out_planes[1] = {(uint8_t *) dec->buffer};
    int converted = swr_convert(dec->swr, out_planes, capacity, (const uint8_t **) frame->extended_data, frame->nb_samples);
    av_frame_unref(frame);
    if (converted < 0) {
        return CAV_ERROR;
    }
    *samples = dec->buffer;
    *frames = converted;
    return converted > 0 ? CAV_OK : CAV_AGAIN;
}

void cav_adec_flush(cav_adec *dec) {
    avcodec_flush_buffers(dec->ctx);
    swr_free(&dec->swr);
    av_channel_layout_uninit(&dec->in_layout);
}

void cav_adec_close(cav_adec *dec) {
    if (!dec) {
        return;
    }
    av_frame_free(&dec->scratch);
    swr_free(&dec->swr);
    av_channel_layout_uninit(&dec->in_layout);
    av_free(dec->buffer);
    avcodec_free_context(&dec->ctx);
    av_free(dec);
}
