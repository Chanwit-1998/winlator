package com.winlator.renderer;

public class ViewTransformation {
    public static final int SCALE_MODE_FIT = 0;
    public static final int SCALE_MODE_FILL = 1;
    public static final int SCALE_MODE_STRETCH = 2;

    public int viewOffsetX;
    public int viewOffsetY;
    public int viewWidth;
    public int viewHeight;
    public float aspect;
    public float scaleX;
    public float scaleY;
    public float sceneScaleX;
    public float sceneScaleY;
    public float sceneOffsetX;
    public float sceneOffsetY;

    public void update(int outerWidth, int outerHeight, int innerWidth, int innerHeight) {
        update(outerWidth, outerHeight, innerWidth, innerHeight, SCALE_MODE_FIT);
    }

    public void update(int outerWidth, int outerHeight, int innerWidth, int innerHeight, int scaleMode) {
        if (outerWidth <= 0 || outerHeight <= 0 || innerWidth <= 0 || innerHeight <= 0) return;

        if (scaleMode == SCALE_MODE_STRETCH) {
            scaleX = (float)outerWidth / innerWidth;
            scaleY = (float)outerHeight / innerHeight;
            aspect = Math.min(scaleX, scaleY);
            viewWidth = outerWidth;
            viewHeight = outerHeight;
            viewOffsetX = 0;
            viewOffsetY = 0;
            sceneScaleX = 1.0f;
            sceneScaleY = 1.0f;
            sceneOffsetX = 0.0f;
            sceneOffsetY = 0.0f;
            return;
        }

        if (scaleMode == SCALE_MODE_FILL) {
            aspect = Math.max((float)outerWidth / innerWidth, (float)outerHeight / innerHeight);
        }
        else {
            aspect = Math.min((float)outerWidth / innerWidth, (float)outerHeight / innerHeight);
        }

        scaleX = aspect;
        scaleY = aspect;
        viewWidth = (int)Math.ceil(innerWidth * aspect);
        viewHeight = (int)Math.ceil(innerHeight * aspect);
        viewOffsetX = (int)((outerWidth - innerWidth * aspect) * 0.5f);
        viewOffsetY = (int)((outerHeight - innerHeight * aspect) * 0.5f);

        sceneScaleX = (innerWidth * aspect) / outerWidth;
        sceneScaleY = (innerHeight * aspect) / outerHeight;
        sceneOffsetX = (innerWidth - innerWidth * sceneScaleX) * 0.5f;
        sceneOffsetY = (innerHeight - innerHeight * sceneScaleY) * 0.5f;
    }
}
