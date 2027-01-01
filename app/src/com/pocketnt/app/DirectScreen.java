package com.pocketnt.app;

import android.net.LocalSocket;
import android.net.LocalSocketAddress;
import android.os.ParcelFileDescriptor;
import android.view.Surface;
import android.view.SurfaceView;

import java.io.IOException;
import java.nio.charset.StandardCharsets;

/**
 * Direct present (kernel/src/win32k/host.cpp): a Vulkan program draws into Android buffers and this shows them on the
 * SurfaceView under the panel, through GL (app/jni/direct). The pixels stay on the GPU: they do not pass through
 * the Windows window's memory or the composed frame. ProgramActivity makes one for its window; the panel's Link
 * calls it as the host says.
 */
final class DirectScreen {
    static {
        System.loadLibrary("direct");
    }

    private final String session;  // the session host's socket; the direct one is its name plus ".direct"
    private final long hwnd;
    private final SurfaceView view;
    private long window;           // native: the Surface as a window, with its GL context
    private LocalSocket socket;
    private ParcelFileDescriptor fd;  // our own copy of the connection's descriptor, for the native side

    DirectScreen(String session, long hwnd, SurfaceView view) {
        this.session = session;
        this.hwnd = hwnd;
        this.view = view;
    }

    /** The swap chain of this window has n buffers of w by h. */
    synchronized boolean configure(int w, int h, int n) {
        if (n <= 0 || n > 8 || w <= 0 || h <= 0) return false;
        if (!open()) return false;
        return nativeConfigure(window, w, h, n, fd.getFd()) != 0;
    }

    /** Takes the buffer the host sent and shows it; false when that failed. */
    synchronized boolean show(int slot) {
        return window != 0 && nativeShow(window) != 0;
    }

    /** The direct session is over (the host said so): ready again for the next swap chain. */
    synchronized void stop() {
        close();
        open();
    }

    /** The SurfaceView has a surface: be available for a swap chain that wants direct present. */
    synchronized void surfaceReady() {
        open();
    }

    /** The SurfaceView has no surface any more. */
    synchronized void surfaceLost() {
        close();
    }

    private boolean open() {
        if (window != 0 && socket != null) return true;
        close();
        Surface s = view.getHolder().getSurface();
        if (s == null || !s.isValid()) return false;
        long w = nativeOpen(s);
        if (w == 0) return false;
        LocalSocket ls = null;
        try {
            ls = new LocalSocket(LocalSocket.SOCKET_STREAM);
            ls.connect(new LocalSocketAddress(session + ".direct", LocalSocketAddress.Namespace.ABSTRACT));
            ls.getOutputStream().write(("G " + hwnd + "\n").getBytes(StandardCharsets.UTF_8));
            fd = ParcelFileDescriptor.dup(ls.getFileDescriptor());
            socket = ls;
            window = w;
            return true;
        } catch (IOException | RuntimeException e) {
            if (ls != null) {
                try {
                    ls.close();
                } catch (IOException ignored) {
                }
            }
            socket = null;
            fd = null;
            nativeClose(w);
            return false;
        }
    }

    private void close() {
        if (fd != null) {
            try {
                fd.close();
            } catch (IOException ignored) {
            }
            fd = null;
        }
        if (socket != null) {
            try {
                socket.close();
            } catch (IOException ignored) {
            }
            socket = null;
        }
        if (window != 0) {
            nativeClose(window);
            window = 0;
        }
    }

    private static native long nativeOpen(Surface surface);

    private static native void nativeClose(long window);

    private static native int nativeConfigure(long window, int w, int h, int n, int fd);

    private static native int nativeShow(long window);
}
