package com.winlator.widget;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.StateListDrawable;
import android.os.Handler;
import android.os.Looper;
import android.view.InputDevice;
import android.view.MotionEvent;
import android.view.View;
import android.view.ViewGroup;
import android.widget.FrameLayout;

import com.winlator.core.AppUtils;
import com.winlator.math.Mathf;
import com.winlator.math.XForm;
import com.winlator.renderer.GLRenderer;
import com.winlator.renderer.ViewTransformation;
import com.winlator.winhandler.MouseEventFlags;
import com.winlator.winhandler.WinHandler;
import com.winlator.xserver.Pointer;
import com.winlator.xserver.XServer;

public class TouchpadView extends View implements View.OnCapturedPointerListener {
    private static final byte MAX_FINGERS = 4;
    private static final short MAX_TWO_FINGERS_SCROLL_DISTANCE = 350;
    private static final long LONG_PRESS_MILLISECONDS = 450;
    private static final float PINCH_ZOOM_SENSITIVITY = 0.004f;
    public static final byte MAX_TAP_TRAVEL_DISTANCE = 10;
    public static final short MAX_TAP_MILLISECONDS = 200;
    public static final float CURSOR_ACCELERATION = 1.5f;
    public static final byte CURSOR_ACCELERATION_THRESHOLD = 6;

    private final Finger[] fingers = new Finger[MAX_FINGERS];
    private byte numFingers = 0;
    private float sensitivity = 1.0f;
    private boolean mouseAcceleration = false;
    private float mouseAccelerationAmount = CURSOR_ACCELERATION;
    private Finger mouseMoveFinger = null;
    private boolean pointerButtonLeftEnabled = true;
    private boolean pointerButtonRightEnabled = true;
    private boolean moveCursorToTouchpoint = false;
    private boolean directTouchMode = false;
    private Finger fingerPointerButtonLeft;
    private Finger fingerPointerButtonRight;
    private float scrollAccumY = 0;
    private boolean scrolling = false;
    private boolean pinching = false;
    private float lastPinchDistance = 0;
    private boolean directDragging = false;
    private boolean longPressTriggered = false;
    private final Handler touchHandler = new Handler(Looper.getMainLooper());
    private Runnable longPressRunnable;
    private final XServer xServer;
    private Runnable fourFingersTapCallback;
    private final float[] xform = XForm.getInstance();
    private final float[] tmpPoint = new float[2];

    public TouchpadView(Context context, XServer xServer, boolean capturePointerOnExternalMouse) {
        super(context);
        this.xServer = xServer;
        setLayoutParams(new FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        setBackground(createTransparentBackground());
        setClickable(true);
        setFocusable(true);
        setFocusableInTouchMode(capturePointerOnExternalMouse);
        updateXform(AppUtils.getScreenWidth(), AppUtils.getScreenHeight(), xServer.screenInfo.width, xServer.screenInfo.height);

        if (capturePointerOnExternalMouse) {
            setOnCapturedPointerListener(this);
            setOnClickListener(view -> {
                if (requestFocus()) requestPointerCapture();
            });
        }
    }

    private static StateListDrawable createTransparentBackground() {
        StateListDrawable stateListDrawable = new StateListDrawable();
        ColorDrawable focusedDrawable = new ColorDrawable(Color.TRANSPARENT);
        ColorDrawable defaultDrawable = new ColorDrawable(Color.TRANSPARENT);

        stateListDrawable.addState(new int[]{android.R.attr.state_focused}, focusedDrawable);
        stateListDrawable.addState(new int[0], defaultDrawable);
        return stateListDrawable;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        updateXform(w, h, xServer.screenInfo.width, xServer.screenInfo.height);
    }

    public void refreshXform() {
        int w = getWidth() > 0 ? getWidth() : AppUtils.getScreenWidth();
        int h = getHeight() > 0 ? getHeight() : AppUtils.getScreenHeight();
        updateXform(w, h, xServer.screenInfo.width, xServer.screenInfo.height);
    }

    private void updateXform(int outerWidth, int outerHeight, int innerWidth, int innerHeight) {
        GLRenderer renderer = xServer.getRenderer();
        int scaleMode = renderer != null ? renderer.getScaleMode() : ViewTransformation.SCALE_MODE_FIT;
        ViewTransformation viewTransformation = new ViewTransformation();
        viewTransformation.update(outerWidth, outerHeight, innerWidth, innerHeight, scaleMode);

        if (renderer != null && (renderer.isFullscreen() || scaleMode == ViewTransformation.SCALE_MODE_STRETCH)) {
            XForm.makeScale(xform, (float)innerWidth / Math.max(1, outerWidth), (float)innerHeight / Math.max(1, outerHeight));
        }
        else {
            float invAspect = 1.0f / viewTransformation.aspect;
            XForm.makeTranslation(xform, -viewTransformation.viewOffsetX, -viewTransformation.viewOffsetY);
            XForm.scale(xform, invAspect, invAspect);
        }
    }

    private void transformTouchPoint(float viewX, float viewY, float[] out) {
        GLRenderer renderer = xServer.getRenderer();
        if (renderer != null && getWidth() > 0 && getHeight() > 0) {
            renderer.transformViewPointToXServer(viewX, viewY, getWidth(), getHeight(), out);
        }
        else {
            XForm.transformPoint(xform, viewX, viewY, out);
        }
    }

    private void cancelDirectLongPress() {
        if (longPressRunnable != null) {
            touchHandler.removeCallbacks(longPressRunnable);
            longPressRunnable = null;
        }
    }

    private class Finger {
        private int x;
        private int y;
        private final int startX;
        private final int startY;
        private int lastX;
        private int lastY;
        private final float rawX;
        private float currRawX;
        private float currRawY;
        private final long touchTime;

        public Finger(float x, float y) {
            this.rawX = this.currRawX = x;
            this.currRawY = y;
            transformTouchPoint(x, y, tmpPoint);
            this.x = this.startX = this.lastX = (int)tmpPoint[0];
            this.y = this.startY = this.lastY = (int)tmpPoint[1];
            touchTime = System.currentTimeMillis();
        }

        public void update(float x, float y) {
            this.currRawX = x;
            this.currRawY = y;
            lastX = this.x;
            lastY = this.y;
            transformTouchPoint(x, y, tmpPoint);
            this.x = (int)tmpPoint[0];
            this.y = (int)tmpPoint[1];
        }

        private int deltaX() {
            float dx = (x - lastX) * sensitivity;
            if (Math.abs(dx) > CURSOR_ACCELERATION_THRESHOLD) {
                dx *= CURSOR_ACCELERATION;
            }
            return Mathf.roundPoint(dx);
        }

        private int deltaY() {
            float dy = (y - lastY) * sensitivity;
            if (Math.abs(dy) > CURSOR_ACCELERATION_THRESHOLD) {
                dy *= CURSOR_ACCELERATION;
            }
            return Mathf.roundPoint(dy);
        }

        private boolean isTap() {
            return (System.currentTimeMillis() - touchTime) < MAX_TAP_MILLISECONDS && travelDistance() < MAX_TAP_TRAVEL_DISTANCE;
        }

        private float travelDistance() {
            return (float)Math.hypot(x - startX, y - startY);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        GLRenderer renderer = xServer.getRenderer();
        if (renderer != null) renderer.markInteractive();

        int actionIndex = event.getActionIndex();
        int pointerId = event.getPointerId(actionIndex);
        int actionMasked = event.getActionMasked();
        if (pointerId >= MAX_FINGERS) return true;

        switch (actionMasked) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                if (event.isFromSource(InputDevice.SOURCE_MOUSE)) return true;
                scrollAccumY = 0;
                scrolling = false;
                pinching = false;
                lastPinchDistance = 0;
                fingers[pointerId] = new Finger(event.getX(actionIndex), event.getY(actionIndex));
                numFingers++;

                if (directTouchMode) {
                    if (numFingers == 1) {
                        directDragging = false;
                        longPressTriggered = false;
                        final Finger downFinger = fingers[pointerId];
                        xServer.injectPointerMove(downFinger.x, downFinger.y);
                        cancelDirectLongPress();
                        longPressRunnable = () -> {
                            if (directTouchMode && numFingers == 1 && !directDragging && downFinger.travelDistance() < MAX_TAP_TRAVEL_DISTANCE) {
                                longPressTriggered = true;
                                xServer.injectPointerMove(downFinger.x, downFinger.y);
                                pressPointerButtonRight(downFinger);
                                releasePointerButtonRight(downFinger);
                            }
                        };
                        touchHandler.postDelayed(longPressRunnable, LONG_PRESS_MILLISECONDS);
                    }
                    else {
                        cancelDirectLongPress();
                        if (numFingers == 2) {
                            Finger other = findSecondFinger(fingers[pointerId]);
                            if (other != null) {
                                lastPinchDistance = (float)Math.hypot(fingers[pointerId].currRawX - other.currRawX, fingers[pointerId].currRawY - other.currRawY);
                            }
                        }
                    }
                }
                break;

            case MotionEvent.ACTION_MOVE:
                if (event.isFromSource(InputDevice.SOURCE_MOUSE)) {
                    transformTouchPoint(event.getX(), event.getY(), tmpPoint);
                    if (isEnabled()) xServer.injectPointerMove((int)tmpPoint[0], (int)tmpPoint[1]);
                }
                else {
                    for (byte i = 0; i < MAX_FINGERS; i++) {
                        if (fingers[i] != null) {
                            int pointerIndex = event.findPointerIndex(i);
                            if (pointerIndex >= 0) {
                                fingers[i].update(event.getX(pointerIndex), event.getY(pointerIndex));
                                handleFingerMove(fingers[i]);
                            }
                            else {
                                handleFingerUp(fingers[i]);
                                fingers[i] = null;
                                numFingers--;
                            }
                        }
                    }
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                cancelDirectLongPress();
                if (fingers[pointerId] != null) {
                    fingers[pointerId].update(event.getX(actionIndex), event.getY(actionIndex));
                    handleFingerUp(fingers[pointerId]);
                    fingers[pointerId] = null;
                    numFingers--;
                }
                if (numFingers <= 0) {
                    numFingers = 0;
                    directDragging = false;
                    longPressTriggered = false;
                    pinching = false;
                    lastPinchDistance = 0;
                }
                break;

            case MotionEvent.ACTION_CANCEL:
                cancelDirectLongPress();
                for (byte i = 0; i < MAX_FINGERS; i++) fingers[i] = null;
                numFingers = 0;
                directDragging = false;
                longPressTriggered = false;
                pinching = false;
                lastPinchDistance = 0;
                break;
        }

        return true;
    }

    private void handleFingerUp(Finger finger1) {
        switch (numFingers) {
            case 1:
                if (directTouchMode) {
                    if (directDragging) {
                        directDragging = false;
                    }
                    else if (!longPressTriggered && finger1.travelDistance() < MAX_TAP_TRAVEL_DISTANCE) {
                        xServer.injectPointerMove(finger1.x, finger1.y);
                        pressPointerButtonLeft(finger1);
                    }
                }
                else if (finger1.isTap()) {
                    if (moveCursorToTouchpoint) xServer.injectPointerMove(finger1.x, finger1.y);
                    pressPointerButtonLeft(finger1);
                }
                break;
            case 2:
                Finger finger2 = findSecondFinger(finger1);
                if (finger2 != null && finger1.isTap() && !pinching) pressPointerButtonRight(finger1);
                break;
            case 4:
                if (fourFingersTapCallback != null) {
                    for (byte i = 0; i < 4; i++) {
                        if (fingers[i] != null && !fingers[i].isTap()) return;
                    }
                    fourFingersTapCallback.run();
                }
                break;
        }

        releasePointerButtonLeft(finger1);
        releasePointerButtonRight(finger1);
    }

    private void handleFingerMove(Finger finger1) {
        if (!isEnabled()) return;
        boolean skipPointerMove = false;

        Finger finger2 = numFingers == 2 ? findSecondFinger(finger1) : null;
        if (finger2 != null) {
            if (directTouchMode) {
                GLRenderer renderer = xServer.getRenderer();
                float rawDistance = (float)Math.hypot(finger1.currRawX - finger2.currRawX, finger1.currRawY - finger2.currRawY);
                if (renderer != null && lastPinchDistance > 0 && Math.abs(rawDistance - lastPinchDistance) > 22f) {
                    float zoomDelta = (rawDistance - lastPinchDistance) * PINCH_ZOOM_SENSITIVITY;
                    float nextZoom = Mathf.clamp(renderer.getMagnifierZoom() + zoomDelta, 1.0f, 3.0f);
                    renderer.setMagnifierZoom(nextZoom);
                    lastPinchDistance = rawDistance;
                    pinching = true;
                    scrolling = true;
                    return;
                }
            }

            final float resolutionScale = 1000.0f / Math.min(xServer.screenInfo.width, xServer.screenInfo.height);
            float currDistance = (float)Math.hypot(finger1.x - finger2.x, finger1.y - finger2.y) * resolutionScale;

            if (currDistance < MAX_TWO_FINGERS_SCROLL_DISTANCE) {
                scrollAccumY += ((finger1.y + finger2.y) * 0.5f) - (finger1.lastY + finger2.lastY) * 0.5f;

                if (scrollAccumY < -100) {
                    xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_DOWN);
                    xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_DOWN);
                    scrollAccumY = 0;
                }
                else if (scrollAccumY > 100) {
                    xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_UP);
                    xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_UP);
                    scrollAccumY = 0;
                }
                scrolling = true;
            }
            else if (currDistance >= MAX_TWO_FINGERS_SCROLL_DISTANCE && !xServer.pointer.isButtonPressed(Pointer.Button.BUTTON_LEFT) &&
                     finger2.travelDistance() < MAX_TAP_TRAVEL_DISTANCE) {
                pressPointerButtonLeft(finger1);
                skipPointerMove = true;
            }
        }

        if (!scrolling && numFingers <= 2 && !skipPointerMove) {
            if (directTouchMode && numFingers == 1) {
                if (!longPressTriggered) {
                    if (!directDragging && finger1.travelDistance() >= MAX_TAP_TRAVEL_DISTANCE) {
                        cancelDirectLongPress();
                        directDragging = true;
                        pressPointerButtonLeft(finger1);
                    }
                    xServer.injectPointerMove(finger1.x, finger1.y);
                }
            }
            else if (moveCursorToTouchpoint && numFingers == 1) {
                xServer.injectPointerMove(finger1.x, finger1.y);
            }
            else {
                int dx = finger1.deltaX();
                int dy = finger1.deltaY();

                WinHandler winHandler = xServer.getWinHandler();
                if (xServer.isRelativeMouseMovement()) {
                    winHandler.mouseEvent(MouseEventFlags.MOVE, dx, dy, 0);
                }
                else xServer.injectPointerMoveDelta(dx, dy);
            }
        }
    }

    public void mouseMove(float x, float y, int action) {
        switch (action) {
            case MotionEvent.ACTION_DOWN:
                mouseMoveFinger = new Finger(x, y);
                break;
            case MotionEvent.ACTION_MOVE:
                if (mouseMoveFinger != null) {
                    mouseMoveFinger.update(x, y);
                    handleFingerMove(mouseMoveFinger);
                }
                break;
            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                mouseMoveFinger = null;
                break;
        }
    }

    private Finger findSecondFinger(Finger finger) {
        for (byte i = 0; i < MAX_FINGERS; i++) {
            if (fingers[i] != null && fingers[i] != finger) return fingers[i];
        }
        return null;
    }

    private void pressPointerButtonLeft(Finger finger) {
        if (isEnabled() && pointerButtonLeftEnabled && !xServer.pointer.isButtonPressed(Pointer.Button.BUTTON_LEFT)) {
            xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT);
            fingerPointerButtonLeft = finger;
        }
    }

    private void pressPointerButtonRight(Finger finger) {
        if (isEnabled() && pointerButtonRightEnabled && !xServer.pointer.isButtonPressed(Pointer.Button.BUTTON_RIGHT)) {
            xServer.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT);
            fingerPointerButtonRight = finger;
        }
    }

    private void releasePointerButtonLeft(final Finger finger) {
        if (isEnabled() && pointerButtonLeftEnabled && finger == fingerPointerButtonLeft && xServer.pointer.isButtonPressed(Pointer.Button.BUTTON_LEFT)) {
            postDelayed(() -> {
                xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT);
                fingerPointerButtonLeft = null;
            }, directTouchMode ? 16 : 30);
        }
    }

    private void releasePointerButtonRight(final Finger finger) {
        if (isEnabled() && pointerButtonRightEnabled && finger == fingerPointerButtonRight && xServer.pointer.isButtonPressed(Pointer.Button.BUTTON_RIGHT)) {
            postDelayed(() -> {
                xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT);
                fingerPointerButtonRight = null;
            }, directTouchMode ? 16 : 30);
        }
    }

    public void setSensitivity(float sensitivity) {
        this.sensitivity = sensitivity;
    }

    public void setMouseAcceleration(boolean mouseAcceleration) {
        this.mouseAcceleration = mouseAcceleration;
    }

    public void setMouseAccelerationAmount(float mouseAccelerationAmount) {
        this.mouseAccelerationAmount = mouseAccelerationAmount;
    }

    public boolean isPointerButtonLeftEnabled() {
        return pointerButtonLeftEnabled;
    }

    public void setPointerButtonLeftEnabled(boolean pointerButtonLeftEnabled) {
        this.pointerButtonLeftEnabled = pointerButtonLeftEnabled;
    }

    public boolean isPointerButtonRightEnabled() {
        return pointerButtonRightEnabled;
    }

    public void setPointerButtonRightEnabled(boolean pointerButtonRightEnabled) {
        this.pointerButtonRightEnabled = pointerButtonRightEnabled;
    }

    public void setFourFingersTapCallback(Runnable fourFingersTapCallback) {
        this.fourFingersTapCallback = fourFingersTapCallback;
    }

    public boolean isMoveCursorToTouchpoint() {
        return moveCursorToTouchpoint;
    }

    public void setMoveCursorToTouchpoint(boolean moveCursorToTouchpoint) {
        this.moveCursorToTouchpoint = moveCursorToTouchpoint;
    }

    public boolean isDirectTouchMode() {
        return directTouchMode;
    }

    public void setDirectTouchMode(boolean directTouchMode) {
        this.directTouchMode = directTouchMode;
        cancelDirectLongPress();
        directDragging = false;
        longPressTriggered = false;
    }

    public boolean onExternalMouseEvent(MotionEvent event) {
        boolean handled = false;
        if (isEnabled() && event.isFromSource(InputDevice.SOURCE_MOUSE)) {
            int actionButton = event.getActionButton();
            switch (event.getAction()) {
                case MotionEvent.ACTION_BUTTON_PRESS:
                    if (actionButton == MotionEvent.BUTTON_PRIMARY) {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_LEFT);
                    }
                    else if (actionButton == MotionEvent.BUTTON_SECONDARY) {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_RIGHT);
                    }
                    handled = true;
                    break;
                case MotionEvent.ACTION_BUTTON_RELEASE:
                    if (actionButton == MotionEvent.BUTTON_PRIMARY) {
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_LEFT);
                    }
                    else if (actionButton == MotionEvent.BUTTON_SECONDARY) {
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_RIGHT);
                    }
                    handled = true;
                    break;
                case MotionEvent.ACTION_HOVER_MOVE:
                    transformTouchPoint(event.getX(), event.getY(), tmpPoint);
                    xServer.injectPointerMove((int)tmpPoint[0], (int)tmpPoint[1]);
                    handled = true;
                    break;
                case MotionEvent.ACTION_SCROLL:
                    float scrollY = event.getAxisValue(MotionEvent.AXIS_VSCROLL);
                    if (scrollY <= -1.0f) {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_DOWN);
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_DOWN);
                    }
                    else if (scrollY >= 1.0f) {
                        xServer.injectPointerButtonPress(Pointer.Button.BUTTON_SCROLL_UP);
                        xServer.injectPointerButtonRelease(Pointer.Button.BUTTON_SCROLL_UP);
                    }
                    handled = true;
                    break;
            }
        }
        return handled;
    }

    public float[] computeDeltaPoint(float lastX, float lastY, float x, float y) {
        final float[] result = {0, 0};

        transformTouchPoint(lastX, lastY, result);
        lastX = result[0];
        lastY = result[1];

        transformTouchPoint(x, y, result);
        x = result[0];
        y = result[1];

        result[0] = x - lastX;
        result[1] = y - lastY;
        return result;
    }

    @Override
    public boolean onCapturedPointer(View view, MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_MOVE) {
            float dx = event.getX();
            for (int i = 0; i < event.getHistorySize(); i++) dx += event.getHistoricalX(i);
            dx *= sensitivity;
            if (mouseAcceleration && Math.abs(dx) > CURSOR_ACCELERATION_THRESHOLD) dx *= mouseAccelerationAmount;

            float dy = event.getY();
            for (int i = 0; i < event.getHistorySize(); i++) dy += event.getHistoricalY(i);
            dy *= sensitivity;
            if (mouseAcceleration && Math.abs(dy) > CURSOR_ACCELERATION_THRESHOLD) dy *= mouseAccelerationAmount;

            xServer.injectPointerMoveDelta(Mathf.roundPoint(dx), Mathf.roundPoint(dy));
            return true;
        }
        else {
            event.setSource(event.getSource() | InputDevice.SOURCE_MOUSE);
            return onExternalMouseEvent(event);
        }
    }
}
