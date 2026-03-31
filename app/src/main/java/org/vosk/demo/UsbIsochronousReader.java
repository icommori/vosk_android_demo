package org.vosk.demo;

public class UsbIsochronousReader {
    static {
        System.loadLibrary("usb_isoc");
    }

    public interface DataCallback {
        void onData(byte[] data);
    }

    /**
     * Blocking streaming loop. Calls callback.onData() for each batch of PCM data.
     * Returns when nativeStop() is called or an error occurs.
     *
     * @param fd            UsbDeviceConnection.getFileDescriptor()
     * @param interfaceNum  UsbInterface.getId()
     * @param altSetting    UsbInterface.getAlternateSetting()
     * @param endpointAddr  UsbEndpoint.getAddress()
     * @param maxPacketSize UsbEndpoint.getMaxPacketSize()
     * @param sampleRate    e.g. 48000
     * @param callback      receives raw PCM chunks
     */
    public static native void nativeStreamLoop(
            int fd, int interfaceNum, int altSetting,
            int endpointAddr, int maxPacketSize, int sampleRate,
            DataCallback callback);

    /** Signal the streaming loop to stop. Thread-safe. */
    public static native void nativeStop();
}
