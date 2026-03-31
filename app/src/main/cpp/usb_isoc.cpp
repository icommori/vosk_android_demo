/*
 * USB isochronous streaming for Android USB Host API.
 * Uses USBDEVFS ioctls directly on the fd from UsbDeviceConnection.getFileDescriptor().
 * Struct definitions match the Linux kernel ABI (from <linux/usbdevice_fs.h>).
 */
#include <jni.h>
#include <errno.h>
#include <stdlib.h>
#include <string.h>
#include <unistd.h>
#include <sys/ioctl.h>
#include <android/log.h>
#include <stdatomic.h>
#include <stdint.h>

#define TAG "innocomm_jni"
#define LOGD(...) __android_log_print(ANDROID_LOG_DEBUG, TAG, __VA_ARGS__)
#define LOGI(...) __android_log_print(ANDROID_LOG_INFO,  TAG, __VA_ARGS__)
#define LOGW(...) __android_log_print(ANDROID_LOG_WARN,  TAG, __VA_ARGS__)
#define LOGE(...) __android_log_print(ANDROID_LOG_ERROR, TAG, __VA_ARGS__)

/* ---- Linux USBDEVFS structs (replicate from kernel header to avoid NDK gaps) ---- */

struct my_iso_desc {
    unsigned int length;
    unsigned int actual_length;
    unsigned int status;
};

struct my_urb {
    unsigned char  type;
    unsigned char  endpoint;
    int            status;
    unsigned int   flags;
    void          *buffer;
    int            buffer_length;
    int            actual_length;
    int            start_frame;
    union {
        int          number_of_packets;
        unsigned int stream_id;
    };
    int            error_count;
    unsigned int   signr;
    void          *usercontext;
    struct my_iso_desc iso_frame_desc[]; /* flexible array */
};

struct my_setinterface {
    unsigned int interface;
    unsigned int altsetting;
};

struct my_ctrl {
    uint8_t  bRequestType;
    uint8_t  bRequest;
    uint16_t wValue;
    uint16_t wIndex;
    uint16_t wLength;
    uint32_t timeout;
    void    *data;
};

/* ioctl numbers */
#define MY_SUBMITURB      _IOR('U', 10, struct my_urb)
#define MY_DISCARDURB     _IO ('U', 11)
#define MY_REAPURBNDELAY  _IOW('U', 13, void *)
#define MY_SETINTERFACE   _IOR('U', 4,  struct my_setinterface)
#define MY_CLAIMINTERFACE _IOR('U', 15, unsigned int)
#define MY_CONTROL        _IOWR('U', 0, struct my_ctrl)

#define URB_TYPE_ISO  0
#define URB_ISO_ASAP  2

#define NUM_URBS    4
#define NUM_PACKETS 8

static atomic_int g_stop = 0;

/* ---- exported JNI functions ---- */
extern "C" {

JNIEXPORT void JNICALL
Java_org_vosk_demo_UsbIsochronousReader_nativeStop(JNIEnv *, jclass) {
    atomic_store(&g_stop, 1);
}

/**
 * Streaming loop – blocks until nativeStop() is called or an error occurs.
 * Calls callback.onData(byte[]) for each batch of audio data.
 *
 * interfaceNum  = UsbInterface.getId()         (bInterfaceNumber)
 * altSetting    = UsbInterface.getAlternateSetting()
 * endpointAddr  = UsbEndpoint.getAddress()     e.g. 0x82
 * maxPacketSize = UsbEndpoint.getMaxPacketSize()
 */
JNIEXPORT void JNICALL
Java_org_vosk_demo_UsbIsochronousReader_nativeStreamLoop(
        JNIEnv *env, jclass,
        jint fd, jint interfaceNum, jint altSetting,
        jint endpointAddr, jint maxPacketSize, jint sampleRate,
        jobject callback) {

    atomic_store(&g_stop, 0);

    /* --- resolve Java callback --- */
    jclass  cbCls  = env->GetObjectClass(callback);
    jmethodID onData = env->GetMethodID(cbCls, "onData", "([B)V");
    if (!onData) { LOGE("onData not found"); return; }

    /* --- claim interface (kernel may already have it) --- */
    unsigned int iface_num = (unsigned int)interfaceNum;
    int ret = ioctl(fd, MY_CLAIMINTERFACE, &iface_num);
    LOGD("CLAIMINTERFACE %d: ret=%d errno=%d", interfaceNum, ret, ret < 0 ? errno : 0);

    /* --- set alternate setting to enable streaming endpoint --- */
    struct my_setinterface si;
    si.interface  = (unsigned int)interfaceNum;
    si.altsetting = (unsigned int)altSetting;
    ret = ioctl(fd, MY_SETINTERFACE, &si);
    if (ret < 0) {
        LOGE("SETINTERFACE if=%d alt=%d failed: %s", interfaceNum, altSetting, strerror(errno));
        return;
    }
    LOGD("SETINTERFACE if=%d alt=%d OK", interfaceNum, altSetting);

    /* --- UAC1 SET_CUR: set sample rate on endpoint --- */
    unsigned char rate[3] = {
        (unsigned char)( sampleRate        & 0xFF),
        (unsigned char)((sampleRate >>  8) & 0xFF),
        (unsigned char)((sampleRate >> 16) & 0xFF)
    };
    struct my_ctrl ctrl = {};
    ctrl.bRequestType = 0x22; /* Class | Endpoint | H-to-D */
    ctrl.bRequest     = 0x01; /* SET_CUR */
    ctrl.wValue       = 0x0100; /* Sampling Freq Control */
    ctrl.wIndex       = (uint16_t)endpointAddr;
    ctrl.wLength      = 3;
    ctrl.timeout      = 1000;
    ctrl.data         = rate;
    ret = ioctl(fd, MY_CONTROL, &ctrl);
    LOGD("SET_CUR sampleRate=%d: ret=%d", sampleRate, ret);

    /* --- allocate URB pool --- */
    int urbBaseSize = (int)(sizeof(struct my_urb) + NUM_PACKETS * sizeof(struct my_iso_desc));
    struct my_urb *urbs[NUM_URBS];
    unsigned char *bufs[NUM_URBS];

    for (int i = 0; i < NUM_URBS; i++) {
        urbs[i] = (struct my_urb *)calloc(1, (size_t)urbBaseSize);
        bufs[i] = (unsigned char *)malloc((size_t)(maxPacketSize * NUM_PACKETS));
        if (!urbs[i] || !bufs[i]) {
            LOGE("alloc failed at i=%d", i);
            for (int j = 0; j <= i; j++) { free(urbs[j]); free(bufs[j]); }
            return;
        }
        urbs[i]->type             = URB_TYPE_ISO;
        urbs[i]->endpoint         = (unsigned char)(endpointAddr & 0xFF);
        urbs[i]->buffer           = bufs[i];
        urbs[i]->buffer_length    = maxPacketSize * NUM_PACKETS;
        urbs[i]->number_of_packets= NUM_PACKETS;
        urbs[i]->flags            = URB_ISO_ASAP;
        for (int j = 0; j < NUM_PACKETS; j++)
            urbs[i]->iso_frame_desc[j].length = (unsigned int)maxPacketSize;
    }

    /* --- submit all URBs initially --- */
    int submitted = 0;
    for (int i = 0; i < NUM_URBS; i++) {
        if (ioctl(fd, MY_SUBMITURB, urbs[i]) < 0) {
            LOGE("initial SUBMITURB %d failed: %s", i, strerror(errno));
        } else {
            submitted++;
        }
    }
    if (submitted == 0) {
        LOGE("no URBs submitted, aborting");
        goto cleanup;
    }
    LOGI("Streaming started: %d URBs, ep=0x%x, pktSize=%d", submitted, endpointAddr, maxPacketSize);

    /* --- streaming loop --- */
    {
        auto *tmp = (unsigned char *)malloc((size_t)(maxPacketSize * NUM_PACKETS));
        if (!tmp) goto cleanup;

        while (!atomic_load(&g_stop)) {
            struct my_urb *reaped = nullptr;
            ret = ioctl(fd, MY_REAPURBNDELAY, &reaped);
            if (ret < 0) {
                if (errno == EAGAIN) { usleep(500); continue; }
                if (errno != ENODEV && errno != EBADF)
                    LOGE("REAPURBNDELAY: %s", strerror(errno));
                break;
            }
            if (!reaped) continue;

            /* collect actual packet data */
            int outLen = 0;
            auto *pkt = (unsigned char *)reaped->buffer;
            for (int i = 0; i < reaped->number_of_packets; i++) {
                int actual = (int)reaped->iso_frame_desc[i].actual_length;
                if (actual > 0) {
                    memcpy(tmp + outLen, pkt, (size_t)actual);
                    outLen += actual;
                }
                pkt += maxPacketSize;
            }

            /* callback to Java */
            if (outLen > 0) {
                jbyteArray arr = env->NewByteArray(outLen);
                if (arr) {
                    env->SetByteArrayRegion(arr, 0, outLen, (jbyte *)tmp);
                    env->CallVoidMethod(callback, onData, arr);
                    env->DeleteLocalRef(arr);
                }
            }

            /* re-submit if still running */
            if (!atomic_load(&g_stop)) {
                for (int i = 0; i < reaped->number_of_packets; i++) {
                    reaped->iso_frame_desc[i].length       = (unsigned int)maxPacketSize;
                    reaped->iso_frame_desc[i].actual_length = 0;
                    reaped->iso_frame_desc[i].status        = 0;
                }
                reaped->actual_length = 0;
                ioctl(fd, MY_SUBMITURB, reaped);
            }
        }
        free(tmp);
    }

    /* --- discard / drain remaining URBs --- */
    for (int i = 0; i < NUM_URBS; i++)
        ioctl(fd, MY_DISCARDURB, urbs[i]);
    {
        struct my_urb *r = nullptr;
        while (ioctl(fd, MY_REAPURBNDELAY, &r) == 0) { /* drain */ }
    }

    /* --- reset to alt 0 (stop streaming) --- */
    si.altsetting = 0;
    ioctl(fd, MY_SETINTERFACE, &si);
    LOGI("Streaming stopped");

cleanup:
    for (int i = 0; i < NUM_URBS; i++) { free(urbs[i]); free(bufs[i]); }
}

} // extern "C"
