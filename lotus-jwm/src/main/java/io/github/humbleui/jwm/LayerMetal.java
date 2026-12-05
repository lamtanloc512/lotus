package io.github.humbleui.jwm;

import org.jetbrains.annotations.ApiStatus;
import io.github.humbleui.jwm.impl.RefCounted;

public class LayerMetal extends RefCounted implements Layer {
    @ApiStatus.Internal public Window _window;
    @ApiStatus.Internal public int _width;
    @ApiStatus.Internal public int _height;
    

    public LayerMetal() {
        super(_nMake());
    }

    @Override
    public void attach(Window window) {
        assert _onUIThread() : "Should be run on UI thread";
        _nAttach(window);
        _window = window;
    }

    @Override
    public void reconfigure() {
        assert _onUIThread() : "Should be run on UI thread";
        _nReconfigure();
    }

    @Override
    public void resize(int width, int height) {
        assert _onUIThread() : "Should be run on UI thread";
        _width = width;
        _height = height;
        _nResize(width, height);
    }

    @Override
    public int getWidth() {
        assert _onUIThread() : "Should be run on UI thread";
        return _width;
    }

    @Override
    public int getHeight() {
        assert _onUIThread() : "Should be run on UI thread";
        return _height;
    }

    /**
     * <p>Presents the drawable {@link #nextDrawableTexturePtr()} gave. With {@link #setPresentsWithTransaction}
     * on, call it on the UI thread; else from any thread, one thread at a time with
     * {@link #nextDrawableTexturePtr()}.</p>
     */
    @Override
    public void swapBuffers() {
        _nSwapBuffers();
    }

    /**
     * <p>Whether a drawable goes up with the window's Core Animation transaction (on: the UI thread presents and
     * a resize shows no stretched frame) or as soon as the GPU is done with it (off: any thread presents).</p>
     */
    public void setPresentsWithTransaction(boolean value) {
        assert _onUIThread() : "Should be run on UI thread";
        _nSetPresentsWithTransaction(value);
    }

    /** <p>Whether a present waits for the display's refresh (on: no tearing) or shows at once.</p> */
    public void setDisplaySyncEnabled(boolean value) {
        assert _onUIThread() : "Should be run on UI thread";
        _nSetDisplaySyncEnabled(value);
    }

    /** <p>Whether the display link logs when it starts and stops, to standard error.</p> */
    public static void setLogging(boolean value) {
        _nSetLogging(value);
    }

    /** <p>Opens an autorelease pool on the calling thread, for a thread AppKit did not start.</p> */
    public static long autoreleasePoolPush() {
        return _nAutoreleasePoolPush();
    }

    /** <p>Drains the pool {@link #autoreleasePoolPush()} opened, on the same thread.</p> */
    public static void autoreleasePoolPop(long pool) {
        _nAutoreleasePoolPop(pool);
    }

    @Override
    public void close() {
        assert _onUIThread() && !isClosed();
        _nClose();
        super.close();
    }

    public long getDevicePtr() {
        assert _onUIThread() : "Should be run on UI thread";
        return _nGetDevicePtr();
    }

    public long getQueuePtr() {
        assert _onUIThread() : "Should be run on UI thread";
        return _nGetQueuePtr();
    }

    /**
     * <p>The texture of the layer's next drawable, waiting for one to be free. Any thread, one thread at a time
     * with {@link #swapBuffers()}.</p>
     */
    public long nextDrawableTexturePtr() {
        return _nNextDrawableTexturePtr();
    }

    @ApiStatus.Internal public static boolean _onUIThread() {
        return App._onUIThread();
    }

    @ApiStatus.Internal public static native long _nMake();
    @ApiStatus.Internal public native void _nAttach(Window window);
    @ApiStatus.Internal public native void _nReconfigure();
    @ApiStatus.Internal public native void _nResize(int width, int height);
    @ApiStatus.Internal public native void _nSwapBuffers();
    @ApiStatus.Internal public native long _nGetMetalLayer();
    @ApiStatus.Internal public native long _nGetDevicePtr();
    @ApiStatus.Internal public native long _nGetQueuePtr();
    @ApiStatus.Internal public native long _nNextDrawableTexturePtr();
    @ApiStatus.Internal public native void _nClose();
    @ApiStatus.Internal public native void _nSetPresentsWithTransaction(boolean value);
    @ApiStatus.Internal public native void _nSetDisplaySyncEnabled(boolean value);
    @ApiStatus.Internal public static native void _nSetLogging(boolean value);
    @ApiStatus.Internal public static native long _nAutoreleasePoolPush();
    @ApiStatus.Internal public static native void _nAutoreleasePoolPop(long pool);
}
