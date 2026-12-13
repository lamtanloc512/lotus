#include "WindowX11.hh"
#include <jni.h>
#include <memory>
#include <cstring>
#include "AppX11.hh"
#include "impl/Library.hh"
#include "impl/JNILocal.hh"
#include <X11/Xatom.h>
#include <X11/extensions/sync.h>
#include <algorithm>
#include <cmath>
#include <ctime>

using namespace jwm;

namespace {

long nowMs() {
    struct timespec ts;
    clock_gettime(CLOCK_MONOTONIC, &ts);
    return ts.tv_sec * 1000 + ts.tv_nsec / 1000000;
}

} // namespace


WindowX11::WindowX11(JNIEnv* env, WindowManagerX11& windowManager):
    jwm::Window(env),
    _windowManager(windowManager)
{
}

WindowX11::~WindowX11() {
    close();
}

void WindowX11::setTitle(const std::string& title) {
    XChangeProperty(_windowManager.getDisplay(),
                    _x11Window,
                    _windowManager.getAtoms()._NET_WM_NAME,
                    _windowManager.getAtoms().UTF8_STRING,
                    8,
                    PropModeReplace,
                    reinterpret_cast<const unsigned char*>(title.c_str()),
                    title.length());
}

void WindowX11::setClass(const std::string& name, const std::string& appClass) {
    XClassHint *classHint = XAllocClassHint();
    if (classHint) {
        classHint->res_name = const_cast<char*>(name.c_str());
        classHint->res_class = const_cast<char*>(appClass.c_str());
        XSetClassHint(_windowManager.getDisplay(), _x11Window, classHint);
        XFree(classHint);
    }
}

void WindowX11::setIconData(int width, int height, const unsigned char* argb) {
    size_t size = width * height;
    size_t count = size + 2;
    std::unique_ptr<long[]> buffer{new long[count]};
    buffer[0] = width;
    buffer[1] = height;
    for (size_t i = 0; i < size; i++) {
        uint32_t c = static_cast<uint32_t>(argb[i*4]) |
                     static_cast<uint32_t>(argb[i*4 + 1]) << 8 |
                     static_cast<uint32_t>(argb[i*4 + 2]) << 16 |
                     static_cast<uint32_t>(argb[i*4 + 3]) << 24;
        buffer[i+2] = c;
    }
    XChangeProperty(_windowManager.getDisplay(),
                    _x11Window,
                    _windowManager.getAtoms()._NET_WM_ICON,
                    XA_CARDINAL,
                    32,
                    PropModeReplace,
                    reinterpret_cast<const unsigned char*>(buffer.get()),
                    count);
}

void WindowX11::setTitlebarVisible(bool isVisible) {
    MotifHints motifHints = {0};

    motifHints.flags = MOTIF_HINTS_DECORATIONS;
    motifHints.decorations = int(isVisible);

    XChangeProperty(_windowManager.getDisplay(),
                    _x11Window,
                    _windowManager.getAtoms()._MOTIF_WM_HINTS,
                    _windowManager.getAtoms()._MOTIF_WM_HINTS,
                    32,
                    PropModeReplace,
                    (unsigned char*) &motifHints,
                    5);
}

void WindowX11::close() {
    if (_x11Window) {
        _windowManager.unregisterWindow(this);
        XDestroyWindow(_windowManager.display, _x11Window);
        _x11Window = 0;
    }
}
void WindowX11::_xSendEventToWM(Atom atom, long a, long b, long c, long d, long e) const {
    XEvent event = { 0 };
    event.type = ClientMessage;
    event.xclient.window = _x11Window;
    event.xclient.format = 32; // data is 32-bit longs
    event.xclient.message_type = atom;
    event.xclient.data.l[0] = a;
    event.xclient.data.l[1] = b;
    event.xclient.data.l[2] = c;
    event.xclient.data.l[3] = d;
    event.xclient.data.l[4] = e;

    XSendEvent(_windowManager.display,
               DefaultRootWindow(_windowManager.display),
               False,
               SubstructureNotifyMask | SubstructureRedirectMask,
               &event);
}
unsigned long WindowX11::_xGetWindowProperty(Atom property, Atom type, unsigned char** value) const {
    Atom actualType;
    int actualFormat;
    unsigned long itemCount, bytesAfter;

    XGetWindowProperty(_windowManager.display,
                       _x11Window,
                       property,
                       0,
                       std::numeric_limits<long>::max(),
                       false,
                       type,
                       &actualType,
                       &actualFormat,
                       &itemCount,
                       &bytesAfter,
                       value);

    return itemCount;
}

void WindowX11::maximize() {
    XWindowAttributes wa;
    XGetWindowAttributes(_windowManager.display, _x11Window, &wa);

    if (wa.map_state == IsViewable) {
        _xSendEventToWM(_windowManager._atoms._NET_WM_STATE,
                        1,
                        _windowManager._atoms._NET_WM_STATE_MAXIMIZED_HORZ,
                        _windowManager._atoms._NET_WM_STATE_MAXIMIZED_VERT,
                        0,
                        0);
    } else {
        Atom* states = nullptr;
        unsigned long count = _xGetWindowProperty(_windowManager._atoms._NET_WM_STATE,
                                                  XA_ATOM,
                                                  reinterpret_cast<unsigned char**>(&states));


        Atom missing[2] = {
            _windowManager._atoms._NET_WM_STATE_MAXIMIZED_VERT,
            _windowManager._atoms._NET_WM_STATE_MAXIMIZED_HORZ
        };
        unsigned long missingCount = 2;

        for (unsigned long i = 0;  i < count;  i++)
        {
            for (unsigned long j = 0;  j < missingCount;  j++)
            {
                if (states[i] == missing[j])
                {
                    missing[j] = missing[missingCount - 1];
                    missingCount--;
                }
            }
        }

        if (states)
            XFree(states);

        if (!missingCount)
            return;

        XChangeProperty(_windowManager.display,
                        _x11Window,
                        _windowManager._atoms._NET_WM_STATE,
                        XA_ATOM,
                        32,
                        PropModeAppend,
                        (unsigned char*) missing,
                        missingCount);
    }
    XFlush(_windowManager.display);
}

void WindowX11::minimize() {
    XIconifyWindow(_windowManager.display, _x11Window, 0);
}

void WindowX11::restore() {
    if (_windowManager._atoms._NET_WM_STATE &&
        _windowManager._atoms._NET_WM_STATE_MAXIMIZED_VERT &&
        _windowManager._atoms._NET_WM_STATE_MAXIMIZED_HORZ) {
            _xSendEventToWM(_windowManager._atoms._NET_WM_STATE,
                            0,
                            _windowManager._atoms._NET_WM_STATE_MAXIMIZED_VERT,
                            _windowManager._atoms._NET_WM_STATE_MAXIMIZED_HORZ,
                            1,
                            0);
    }
}

// The pointer went down on a bar the program draws (no window-manager decorations to drag by):
// one click starts moving the window with the pointer, two toggle the maximized state. The window
// is override-redirect, so the window manager neither moves it on _NET_WM_MOVERESIZE nor gives it
// resize borders: the client moves and resizes it itself, under a pointer grab.
void WindowX11::moveWithPointer(int clicks) {
    Display* display = _windowManager.display;
    if (clicks == 2) {
        bool maximized = false;
        Atom* states = nullptr;
        unsigned long count = _xGetWindowProperty(_windowManager._atoms._NET_WM_STATE,
                                                  XA_ATOM,
                                                  reinterpret_cast<unsigned char**>(&states));
        bool vert = false;
        bool horz = false;
        for (unsigned long i = 0; i < count; ++i) {
            vert = vert || states[i] == _windowManager._atoms._NET_WM_STATE_MAXIMIZED_VERT;
            horz = horz || states[i] == _windowManager._atoms._NET_WM_STATE_MAXIMIZED_HORZ;
        }
        if (states) {
            XFree(states);
        }
        maximized = vert && horz;
        _xSendEventToWM(_windowManager._atoms._NET_WM_STATE,
                        maximized ? 0 : 1,
                        _windowManager._atoms._NET_WM_STATE_MAXIMIZED_VERT,
                        _windowManager._atoms._NET_WM_STATE_MAXIMIZED_HORZ,
                        1,
                        0);
        return;
    }
    if (clicks != 1) {
        return;
    }
    XWindowAttributes wa;
    XGetWindowAttributes(display, _x11Window, &wa);
    ::Window rootReturn;
    ::Window childReturn;
    int rootX = 0;
    int rootY = 0;
    int winX = 0;
    int winY = 0;
    unsigned int mask = 0;
    XQueryPointer(display, DefaultRootWindow(display), &rootReturn, &childReturn, &rootX, &rootY, &winX, &winY, &mask);
    _dragStartWinX = wa.x;
    _dragStartWinY = wa.y;
    _dragStartWinW = wa.width;
    _dragStartWinH = wa.height;
    _sentWinX = wa.x;
    _sentWinY = wa.y;
    _sentWinW = wa.width;
    _sentWinH = wa.height;
    _dragStartPtrX = rootX;
    _dragStartPtrY = rootY;
    _resizing = 0;
    _draggingMove = true;
    XGrabPointer(display, _x11Window, False, ButtonReleaseMask | PointerMotionMask,
                 GrabModeAsync, GrabModeAsync, None, None, CurrentTime);
}

void WindowX11::dragMoveTo(int rootX, int rootY) {
    int x = _dragStartWinX + (rootX - _dragStartPtrX);
    int y = _dragStartWinY + (rootY - _dragStartPtrY);
    if (x == _sentWinX && y == _sentWinY) {
        return;
    }
    _sentWinX = x;
    _sentWinY = y;
    XMoveWindow(_windowManager.display, _x11Window, x, y);
    XFlush(_windowManager.display);
}

void WindowX11::dragResizeTo(int rootX, int rootY) {
    int dx = rootX - _dragStartPtrX;
    int dy = rootY - _dragStartPtrY;
    int x = _dragStartWinX;
    int y = _dragStartWinY;
    int w = _dragStartWinW;
    int h = _dragStartWinH;
    if (_resizing & 1) {
        x += dx;
        w -= dx;
    }
    if (_resizing & 4) {
        w += dx;
    }
    if (_resizing & 2) {
        y += dy;
        h -= dy;
    }
    if (_resizing & 8) {
        h += dy;
    }
    if (w < 100) {
        if (_resizing & 1) {
            x -= 100 - w;
        }
        w = 100;
    }
    if (h < 60) {
        if (_resizing & 2) {
            y -= 60 - h;
        }
        h = 60;
    }
    if (x == _sentWinX && y == _sentWinY && w == _sentWinW && h == _sentWinH) {
        return;
    }
    _sentWinX = x;
    _sentWinY = y;
    _sentWinW = w;
    _sentWinH = h;
    XMoveResizeWindow(_windowManager.display, _x11Window, x, y, w, h);
    XFlush(_windowManager.display);
}

void WindowX11::endDrag() {
    if (isDragging()) {
        XUngrabPointer(_windowManager.display, CurrentTime);
    }
    _draggingMove = false;
    _resizing = 0;
    if (_edgeCursorShown) {
        _edgeCursorShown = false;
        if (auto cursor = _windowManager._cursors[static_cast<int>(_currentCursor)]) {
            XDefineCursor(_windowManager.display, _x11Window, cursor);
        }
    }
    // the size and place the drag ended at, told once: during the drag the compositor stretched the
    // old buffer along, and a Java resize (relayout + repaint) per motion is the lag being avoided
    if (_resizePending) {
        _resizePending = false;
        dispatchPendingResize();
    }
    if (_movePending) {
        _movePending = false;
        int posX = 0;
        int posY = 0;
        getContentPosition(posX, posY);
        jwm::JNILocal<jobject> eventMove(
            app.getJniEnv(),
            classes::EventWindowMove::make(app.getJniEnv(), posX, posY));
        dispatch(eventMove.get());
    }
}

bool WindowX11::resizeDispatchDue() {
    return nowMs() - _lastResizeDispatchMs >= 50;
}

// The final resize of a drag: the size ConfigureNotify kept reporting, dispatched once with its frame.
void WindowX11::dispatchPendingResize() {
    _resizePending = false;
    _lastResizeDispatchMs = nowMs();
    jwm::JNILocal<jobject> eventWindowResize(app.getJniEnv(), classes::EventWindowResize::make(app.getJniEnv(), _width, _height, _width, _height));
    dispatch(eventWindowResize.get());

    if (_layer) {
        _layer->makeCurrent();
        _layer->setVsyncMode(ILayer::VSYNC_DISABLED);
    }
    unsetRedrawRequest();
    dispatch(classes::EventFrame::kInstance);

    if (_layer) {
        _layer->setVsyncMode(ILayer::VSYNC_ADAPTIVE);
    }

    XSyncValue syncValue;
    XSyncIntsToValue(&syncValue, _xsyncRequestCounter.lo, _xsyncRequestCounter.hi);
    XSyncSetCounter(_windowManager.display, _xsyncRequestCounter.counter, syncValue);
}

int WindowX11::edgeAt(int x, int y) {
    if (_width < 0 || _height < 0) {
        return 0;
    }
    int edge = std::max(4, (int)std::lround(6 * getScale()));
    int mask = 0;
    if (x < edge) {
        mask |= 1;
    }
    if (y < edge) {
        mask |= 2;
    }
    if (x >= _width - edge) {
        mask |= 4;
    }
    if (y >= _height - edge) {
        mask |= 8;
    }
    return mask;
}

bool WindowX11::beginResizeAt(int x, int y, int rootX, int rootY) {
    int mask = edgeAt(x, y);
    if (mask == 0) {
        return false;
    }
    XWindowAttributes wa;
    XGetWindowAttributes(_windowManager.display, _x11Window, &wa);
    _dragStartWinX = wa.x;
    _dragStartWinY = wa.y;
    _dragStartWinW = wa.width;
    _dragStartWinH = wa.height;
    _sentWinX = wa.x;
    _sentWinY = wa.y;
    _sentWinW = wa.width;
    _sentWinH = wa.height;
    _dragStartPtrX = rootX;
    _dragStartPtrY = rootY;
    _draggingMove = false;
    _resizing = mask;
    XGrabPointer(_windowManager.display, _x11Window, False, ButtonReleaseMask | PointerMotionMask,
                 GrabModeAsync, GrabModeAsync, None, None, CurrentTime);
    return true;
}

void WindowX11::edgeCursorAt(int x, int y) {
    int mask = edgeAt(x, y);
    if (mask == 0) {
        if (_edgeCursorShown) {
            _edgeCursorShown = false;
            if (auto cursor = _windowManager._cursors[static_cast<int>(_currentCursor)]) {
                XDefineCursor(_windowManager.display, _x11Window, cursor);
            }
        }
        return;
    }
    jwm::MouseCursor cursor = jwm::MouseCursor::ARROW;
    if (mask == (1 | 2) || mask == (4 | 8)) {
        cursor = jwm::MouseCursor::RESIZE_NWSE;
    } else if (mask == (2 | 4) || mask == (1 | 8)) {
        cursor = jwm::MouseCursor::RESIZE_NESW;
    } else if (mask & (1 | 4)) {
        cursor = jwm::MouseCursor::RESIZE_WE;
    } else {
        cursor = jwm::MouseCursor::RESIZE_NS;
    }
    _edgeCursorShown = true;
    if (auto x11Cursor = _windowManager._cursors[static_cast<int>(cursor)]) {
        XDefineCursor(_windowManager.display, _x11Window, x11Cursor);
    }
}

void WindowX11::setFullScreen(bool isFullScreen) {
    // NOTE: Largely borrowed from https://github.com/godotengine/godot/blob/f7cf9fb148140b86ee5795110373a0d55ff32860/platform/linuxbsd/x11/display_server_x11.cpp
    Display* display = _windowManager.display;

    // Should the window be exclusively full screen (i.e. block out other popups).
    // There isn't a HumbleUI setting for this, and my WM defaults to exclusive full-screen,
    // (as does Windows, as I recall) so let's assume that we want the window to be exclusively fullscreen.
    bool isExclusiveFullScreen = true;

    if (isFullScreen) { // and the window is not borderless:
        // Remove window decorations to simulate full screen
        MotifHints hints;
        Atom property;
        hints.flags = 2;
        hints.decorations = 0;
        property = XInternAtom(display, "_MOTIF_WM_HINTS", True);
        if (property != None) {
            XChangeProperty(display, _x11Window, property, property, 32, PropModeReplace, (unsigned char *)&hints, 5);
        }
    }

    XEvent xev;

    memset(&xev, 0, sizeof(xev));
    xev.type = ClientMessage;
    xev.xclient.window = _x11Window;
    xev.xclient.message_type = _windowManager._atoms._NET_WM_STATE;
    xev.xclient.format = 32;
    xev.xclient.data.l[0] = isFullScreen ? _WM_ADD : _WM_REMOVE;
    xev.xclient.data.l[1] = _windowManager._atoms._NET_WM_STATE_FULLSCREEN;
    xev.xclient.data.l[2] = 0;

    XSendEvent(display, DefaultRootWindow(display), False, SubstructureRedirectMask | SubstructureNotifyMask, &xev);

    // set bypass compositor hint
    Atom bypass_compositor = XInternAtom(display, "_NET_WM_BYPASS_COMPOSITOR", True);
    unsigned long compositing_disable_on = 0; // By default, don't allow window compositing

    if (isFullScreen) {
        // NOTE: Compositor flickers. May be an issue.
        if (isExclusiveFullScreen) {
            compositing_disable_on = 1; // Force compositing to disable for efficiency
        } else {
            compositing_disable_on = 2; // Force composition on to allow pop-up windows
        }
    }

    if (bypass_compositor != None) {
        XChangeProperty(display,
                        _x11Window,
                        bypass_compositor,
                        XA_CARDINAL,
                        32,
                        PropModeReplace,
                        (unsigned char *)&compositing_disable_on,
                        1);
    }

    XFlush(display);

    if (!isFullScreen) {
        // Reset window decorations to their previous states
        MotifHints hints;
        Atom property;
        hints.flags = 2;
        hints.decorations = 1; // Add window borders back
        property = XInternAtom(display, "_MOTIF_WM_HINTS", True);
        if (property != None) {
            XChangeProperty(display,
                            _x11Window,
                            property,
                            property,
                            32,
                            PropModeReplace,
                            (unsigned char *)&hints,
                            5);
        }
    }
}

bool WindowX11::isFullScreen() {
    // NOTE: Largely borrowed from https://github.com/godotengine/godot/blob/f7cf9fb148140b86ee5795110373a0d55ff32860/platform/linuxbsd/x11/display_server_x11.cpp
    Display* display = _windowManager.display;

    Atom type;
    int format;
    unsigned long len;
    unsigned long remaining;
    unsigned char *data = nullptr;
    bool retval = false;

    int result = XGetWindowProperty(
        display,
        _x11Window,
        _windowManager._atoms._NET_WM_STATE,
        0,
        1024,
        False,
        XA_ATOM,
        &type,
        &format,
        &len,
        &remaining,
        &data);

    if (result == Success) {
        Atom *atoms = (Atom *)data;
        for (uint64_t i = 0; i < len; i++) {
            if (atoms[i] == _windowManager._atoms._NET_WM_STATE_FULLSCREEN) {
                retval = true;
                break;
            }
        }
        XFree(data);
    }

    return retval;
}

void WindowX11::getDecorations(int& left, int& top, int& right, int& bottom) {
    unsigned long* data = nullptr;
    _xGetWindowProperty(_windowManager.getAtoms()._NET_FRAME_EXTENTS, XA_CARDINAL, reinterpret_cast<unsigned char**>(&data));
    if (data!=nullptr) {
        left   = data[0];
        top    = data[2];
        right  = data[1];
        bottom = data[3];
        XFree(data);
    } else {
        XWindowAttributes xwa;
        XGetWindowAttributes(_windowManager.display, _x11Window, &xwa);
        left   = xwa.x;
        top    = xwa.y;
        right  = 0;
        bottom = 0;
    }
}

void WindowX11::getContentPosition(int& posX, int& posY) {
    int x, y;
    ::Window child;
    XWindowAttributes wa;

    XGetWindowAttributes(_windowManager.display, _x11Window, &wa);


    XTranslateCoordinates(_windowManager.display,
                          _x11Window,
                          wa.root,
                          0, 0,
                          &x, &y,
                          &child);
    posX = x;
    posY = y;
    
}

int WindowX11::getLeft() {
    int x, y;
    getContentPosition(x, y);
    return x;
}

int WindowX11::getTop() {
    int x, y;
    getContentPosition(x, y);
    return y;
}

int WindowX11::getWidth() {
    return _width;
}

int WindowX11::getHeight() {
    return _height;
}

float WindowX11::getScale() {
    return jwm::app.getScale();
}

bool WindowX11::init()
{
    _x11Window = XCreateWindow(_windowManager.getDisplay(),
                               _windowManager.getScreen()->root,
                               0, 0,
                               800, 500,
                               0,
                               _windowManager.getX11VisualDepth(),
                               InputOutput,
                               _windowManager.getX11Visual(),
                               CWColormap | CWEventMask | CWCursor,
                               &_windowManager.getSWA()
    );

    // tell X11 we want to handle close button
    XSetWMProtocols(_windowManager.getDisplay(),
                    _x11Window,
                    &_windowManager.getAtoms().WM_DELETE_WINDOW,
                    WindowManagerX11::Atoms::PROTOCOL_COUNT);

    // IC
    {
        _ic = XCreateIC(_windowManager.getIM(),
                        XNInputStyle,
                        XIMPreeditNothing | XIMStatusNothing,
                        XNClientWindow,
                        _x11Window,
                        nullptr);

        XSetICFocus(_ic);
    }



    // XSync
    {
        XSyncValue value;
        XSyncIntToValue(&value, 0);
        _xsyncRequestCounter.counter = XSyncCreateCounter(_windowManager.getDisplay(), value);
        XChangeProperty(_windowManager.getDisplay(),
                        _x11Window,
                        _windowManager.getAtoms()._NET_WM_SYNC_REQUEST_COUNTER,
                        XA_CARDINAL,
                        32,
                        PropModeReplace,
                        (const unsigned char*)&_xsyncRequestCounter.counter, 1);
        
    }
    _windowManager.registerWindow(this);
    return true;
}

void WindowX11::move(int left, int top) {
    _posX = left;
    _posY = top;
    if (_visible)
        XMoveWindow(_windowManager.display, _x11Window, left, top);
}

void WindowX11::resize(int width, int height) {
    _width = width;
    _height = height;
    if (_visible) {
        XResizeWindow(_windowManager.display, _x11Window, width, height);
        jwm::JNILocal<jobject> eventWindowResize(app.getJniEnv(), classes::EventWindowResize::make(app.getJniEnv(), width, height, width, height));
        dispatch(eventWindowResize.get());
    }
}

void WindowX11::setVisible(bool isVisible) {
    if (_visible != isVisible) {
        _visible = isVisible;
        if (_visible) {
            XMapWindow(_windowManager.getDisplay(), _x11Window);
            if (_posX > 0 && _posY > 0)
                move(_posX, _posY);
            if (_width > 0 && _height > 0)
                resize(_width, _height);
        } else {
            XUnmapWindow(_windowManager.getDisplay(), _x11Window);
        }
    }
}

const ScreenInfo& WindowX11::getScreen() {
    // in X11, there's no straightforward way to get screen of window.
    // instead, we should do it manually using center point of the window and calculating which monitor this point
    // belongs to.

    int centerX = getLeft() + getWidth()  / 2;
    int centerY = getTop()  + getHeight() / 2;
    for (auto& screen : jwm::app.getScreens()) {
        if (screen.bounds.isPointInside(centerX, centerY)) {
            return screen;
        }
    } 

    return *jwm::app.getScreens().begin();
}

void jwm::WindowX11::setCursor(jwm::MouseCursor cursor) {
    _currentCursor = cursor;
    // an edge or corner has hold of the pointer's shape: remember the program's, define it again
    // when the pointer leaves the edge (edgeCursorAt), instead of overwriting the resize cursor
    // the XI and core deliveries of one motion would otherwise fight over
    if (_edgeCursorShown) {
        return;
    }
    if (auto x11Cursor = _windowManager._cursors[static_cast<int>(cursor)]) {
        XDefineCursor(_windowManager.display, _x11Window, x11Cursor);
    } else {
        XUndefineCursor(_windowManager.display, _x11Window);
    }
}

// JNI

extern "C" JNIEXPORT jlong JNICALL Java_io_github_humbleui_jwm_WindowX11__1nMake
  (JNIEnv* env, jclass jclass) {
    std::unique_ptr<WindowX11> instance = std::make_unique<WindowX11>(env, jwm::app.getWindowManager());
    if (instance->init()) {
        return reinterpret_cast<jlong>(instance.release());
    }
    return 0;
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetVisible
  (JNIEnv* env, jobject obj, jboolean isVisible) {
      
    reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj))->setVisible(isVisible);
}

extern "C" JNIEXPORT jobject JNICALL Java_io_github_humbleui_jwm_WindowX11__1nGetWindowRect
  (JNIEnv* env, jobject obj) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    int left, top, right, bottom;
    instance->getDecorations(left, top, right, bottom);
    int x, y;
    instance->getContentPosition(x, y);
    return jwm::classes::IRect::toJavaXYWH(
      env,
      x-left,
      y-top,
      instance->getWidth()+left+right,
      instance->getHeight()+top+bottom
    );
}

extern "C" JNIEXPORT jobject JNICALL Java_io_github_humbleui_jwm_WindowX11__1nGetContentRect
  (JNIEnv* env, jobject obj) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    int left, top, right, bottom;
    instance->getDecorations(left, top, right, bottom);
    return jwm::classes::IRect::toJavaXYWH(
      env,
      left,
      top,
      instance->getWidth(),
      instance->getHeight()
    );
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetWindowPosition
        (JNIEnv* env, jobject obj, int left, int top) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    instance->move(left, top);
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetWindowSize
        (JNIEnv* env, jobject obj, int width, int height) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    // TODO https://github.com/HumbleUI/JWM/issues/109
    instance->resize(width, height);
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetContentSize
        (JNIEnv* env, jobject obj, int width, int height) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    instance->resize(width, height);
}

extern "C" JNIEXPORT jobject JNICALL Java_io_github_humbleui_jwm_WindowX11__1nGetScreen
  (JNIEnv* env, jobject obj) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    return instance->getScreen().asJavaObject(env); 
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nRequestFrame
  (JNIEnv* env, jobject obj) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    instance->requestRedraw();
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nMaximize
  (JNIEnv* env, jobject obj) {
    reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj))->maximize();
}


extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nMinimize
  (JNIEnv* env, jobject obj) {
    reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj))->minimize();
}


extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nRestore
  (JNIEnv* env, jobject obj) {
    reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj))->restore();
}


extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nClose
        (JNIEnv* env, jobject obj) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    instance->close();
}

static std::string bytesToString(JNIEnv* env, jbyteArray arr) {
    jbyte* bytes = env->GetByteArrayElements(arr, nullptr);
    std::string res = { bytes, bytes + env->GetArrayLength(arr) };
    env->ReleaseByteArrayElements(arr, bytes, 0);
    return res;
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetTitle
        (JNIEnv* env, jobject obj, jbyteArray title) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    instance->setTitle(bytesToString(env, title));
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetClassHint
        (JNIEnv* env, jobject obj, jbyteArray name, jbyteArray appClass) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));

    instance->setClass(bytesToString(env, name), bytesToString(env, appClass));
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetIconData
        (JNIEnv* env, jobject obj, jint width, jint height, jbyteArray data) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));

    jbyte* bytes = env->GetByteArrayElements(data, nullptr);
    instance->setIconData(width, height, reinterpret_cast<const unsigned char*>(bytes));
    env->ReleaseByteArrayElements(data, bytes, 0);
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetTitlebarVisible
        (JNIEnv* env, jobject obj, jboolean isVisible) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    instance->setTitlebarVisible(isVisible);
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nMoveWithPointer
        (JNIEnv* env, jobject obj, jint clicks) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    instance->moveWithPointer(clicks);
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetMouseCursor
        (JNIEnv* env, jobject obj, jint idx) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));

    instance->setCursor(static_cast<jwm::MouseCursor>(idx));
}

extern "C" JNIEXPORT void JNICALL Java_io_github_humbleui_jwm_WindowX11__1nSetFullScreen
        (JNIEnv* env, jobject obj, jboolean isFullScreen) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    instance->setFullScreen(isFullScreen);
}

extern "C" JNIEXPORT jboolean JNICALL Java_io_github_humbleui_jwm_WindowX11__1nIsFullScreen
        (JNIEnv* env, jobject obj) {
    jwm::WindowX11* instance = reinterpret_cast<jwm::WindowX11*>(jwm::classes::Native::fromJava(env, obj));
    return instance->isFullScreen();
}
