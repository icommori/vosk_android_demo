package org.vosk.demo;

import android.app.PendingIntent;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.hardware.usb.UsbConstants;
import android.hardware.usb.UsbDevice;
import android.hardware.usb.UsbDeviceConnection;
import android.hardware.usb.UsbEndpoint;
import android.hardware.usb.UsbInterface;
import android.hardware.usb.UsbManager;
import android.os.Build;
import android.util.Log;

public class UsbNativeAudioManager {
    private static final String TAG = "innocomm";
    private static final String ACTION_USB_PERMISSION = "com.innocomm.usb.PERMISSION";

    private final Context mContext;
    private final UsbManager mUsbManager;
    private UsbDeviceConnection mConnection;
    private boolean isRecording = false;

    public interface AudioDataListener {
        /** isochronous 串流真正開始後才會被呼叫(可能在權限對話框關閉之後) */
        void onStarted();
        void onRawPcmReceived(byte[] data);
        void onError(String error);
    }

    public UsbNativeAudioManager(Context context) {
        this.mContext = context;
        this.mUsbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
    }

    /**
     * 裝置是否含有 UVC (USB Video Class) 介面。
     * 這類裝置在系統要求 USB 權限前,必須先取得 CAMERA 執行階段權限,
     * 否則 UsbManager.requestPermission() 會被系統直接拒絕、連對話框都不會出現。
     */
    public static boolean isVideoClassDevice(UsbDevice device) {
        if (device == null) return false;
        if (device.getDeviceClass() == UsbConstants.USB_CLASS_VIDEO) return true;
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            if (device.getInterface(i).getInterfaceClass() == UsbConstants.USB_CLASS_VIDEO) return true;
        }
        return false;
    }

    public void start(UsbDevice device, AudioDataListener listener) {
        if (device == null) { listener.onError("未指定 USB 裝置"); return; }
        checkPermissionAndConnect(device, listener);
    }

    private void checkPermissionAndConnect(final UsbDevice device, AudioDataListener listener) {
        if (mUsbManager.hasPermission(device)) {
            initUsbCommunication(device, listener);
        } else {
            // 必須是 mutable,系統才有辦法把 EXTRA_DEVICE / EXTRA_PERMISSION_GRANTED 塞進來;
            // 而 Android 14+ 禁止 mutable + implicit intent,所以要指定 package。
            Intent intent = new Intent(ACTION_USB_PERMISSION).setPackage(mContext.getPackageName());
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ? PendingIntent.FLAG_MUTABLE : 0;
            PendingIntent pi = PendingIntent.getBroadcast(mContext, 0, intent, flags);
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (ACTION_USB_PERMISSION.equals(intent.getAction())) {
                        UsbDevice d = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                        if (d == null) d = device;
                        if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                            initUsbCommunication(d, listener);
                        } else if (isVideoClassDevice(d) && !hasCameraPermission()) {
                            listener.onError("USB 權限被系統擋下:UVC 裝置需要先授予 CAMERA 權限");
                        } else {
                            listener.onError("使用者拒絕 USB 權限");
                        }
                    }
                    mContext.unregisterReceiver(this);
                }
            };
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                mContext.registerReceiver(receiver, new IntentFilter(ACTION_USB_PERMISSION), Context.RECEIVER_NOT_EXPORTED);
            } else {
                mContext.registerReceiver(receiver, new IntentFilter(ACTION_USB_PERMISSION));
            }
            mUsbManager.requestPermission(device, pi);
        }
    }

    private void initUsbCommunication(UsbDevice device, AudioDataListener listener) {
        UsbInterface audioIface = null;
        UsbEndpoint audioEp = null;
        int maxPkt = -1;

        Log.d(TAG, "Scanning interfaces...");
        for (int i = 0; i < device.getInterfaceCount(); i++) {
            UsbInterface iface = device.getInterface(i);
            if (iface.getInterfaceClass() != UsbConstants.USB_CLASS_AUDIO
                    || iface.getInterfaceSubclass() != 2 /* AudioStreaming */) continue;
            for (int k = 0; k < iface.getEndpointCount(); k++) {
                UsbEndpoint ep = iface.getEndpoint(k);
                if (ep.getDirection() == UsbConstants.USB_DIR_IN
                        && ep.getType() == UsbConstants.USB_ENDPOINT_XFER_ISOC
                        && ep.getMaxPacketSize() > maxPkt) {
                    maxPkt = ep.getMaxPacketSize();
                    audioIface = iface;
                    audioEp = ep;
                    Log.d(TAG, "  Candidate: idx=" + i
                            + " ifId=" + iface.getId()
                            + " alt=" + iface.getAlternateSetting()
                            + " ep=0x" + Integer.toHexString(ep.getAddress())
                            + " maxPkt=" + maxPkt);
                }
            }
        }

        if (audioIface == null) {
            listener.onError("找不到 Audio Streaming isochronous IN endpoint");
            return;
        }

        mConnection = mUsbManager.openDevice(device);
        if (mConnection == null) {
            listener.onError("openDevice 失敗");
            return;
        }

        // Force-claim to evict kernel snd-usb-audio driver
        boolean claimed = mConnection.claimInterface(audioIface, true);
        Log.d(TAG, "claimInterface(force): " + claimed);

        final int ifId  = audioIface.getId();
        final int alt   = audioIface.getAlternateSetting();
        final int epAddr= audioEp.getAddress();
        final int pktSz = maxPkt;
        final int fd    = mConnection.getFileDescriptor();

        Log.d(TAG, "Starting JNI stream: fd=" + fd
                + " if=" + ifId + " alt=" + alt
                + " ep=0x" + Integer.toHexString(epAddr)
                + " maxPkt=" + pktSz);

        isRecording = true;
        listener.onStarted();
        new Thread(() -> {
            UsbIsochronousReader.nativeStreamLoop(
                    fd, ifId, alt, epAddr, pktSz, 48000,
                    data -> {
                        if (isRecording) listener.onRawPcmReceived(data);
                    });
        }, "UsbIsocThread").start();
    }

    private boolean hasCameraPermission() {
        return mContext.checkSelfPermission(android.Manifest.permission.CAMERA)
                == android.content.pm.PackageManager.PERMISSION_GRANTED;
    }

    public void stop() {
        isRecording = false;
        UsbIsochronousReader.nativeStop();
        if (mConnection != null) {
            mConnection.close();
            mConnection = null;
        }
    }
}
