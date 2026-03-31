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
        void onRawPcmReceived(byte[] data);
        void onError(String error);
    }

    public UsbNativeAudioManager(Context context) {
        this.mContext = context;
        this.mUsbManager = (UsbManager) context.getSystemService(Context.USB_SERVICE);
    }

    public void start(UsbDevice device, AudioDataListener listener) {
        if (device == null) { listener.onError("未指定 USB 裝置"); return; }
        checkPermissionAndConnect(device, listener);
    }

    private void checkPermissionAndConnect(UsbDevice device, AudioDataListener listener) {
        if (mUsbManager.hasPermission(device)) {
            initUsbCommunication(device, listener);
        } else {
            int flags = Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0;
            PendingIntent pi = PendingIntent.getBroadcast(mContext, 0, new Intent(ACTION_USB_PERMISSION), flags);
            BroadcastReceiver receiver = new BroadcastReceiver() {
                @Override public void onReceive(Context context, Intent intent) {
                    if (ACTION_USB_PERMISSION.equals(intent.getAction())) {
                        UsbDevice d = intent.getParcelableExtra(UsbManager.EXTRA_DEVICE);
                        if (intent.getBooleanExtra(UsbManager.EXTRA_PERMISSION_GRANTED, false)) {
                            if (d != null) initUsbCommunication(d, listener);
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
        new Thread(() -> {
            UsbIsochronousReader.nativeStreamLoop(
                    fd, ifId, alt, epAddr, pktSz, 48000,
                    data -> {
                        if (isRecording) listener.onRawPcmReceived(data);
                    });
        }, "UsbIsocThread").start();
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
