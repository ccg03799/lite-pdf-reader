package com.litepdf.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.ColorMatrix;
import android.graphics.ColorMatrixColorFilter;
import android.graphics.Matrix;
import android.graphics.PointF;
import android.graphics.drawable.Drawable;
import android.util.AttributeSet;
import android.view.GestureDetector;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.widget.ImageView;

public class ZoomablePageView extends ImageView {

    public interface OnPageInteractionListener {
        void onSingleTap();
        void onSwipeNext();
        void onSwipePrev();
    }

    private final Matrix matrix = new Matrix();
    private final float[] matrixValues = new float[9];

    private float minScale = 1f;
    private float maxScale = 4.5f;
    private float currentScale = 1f;

    private float viewWidth;
    private float viewHeight;
    private float origWidth;
    private float origHeight;

    private final PointF lastTouch = new PointF();
    private final PointF downTouch = new PointF();
    private boolean isDragging = false;
    private boolean isScaling = false;

    private ScaleGestureDetector scaleDetector;
    private GestureDetector gestureDetector;
    private OnPageInteractionListener listener;

    private static final ColorMatrixColorFilter NIGHT_FILTER;

    static {
        ColorMatrix matrix = new ColorMatrix(new float[] {
            -1.0f,  0.0f,  0.0f, 0.0f, 255.0f,
             0.0f, -1.0f,  0.0f, 0.0f, 255.0f,
             0.0f,  0.0f, -1.0f, 0.0f, 255.0f,
             0.0f,  0.0f,  0.0f, 1.0f,   0.0f
        });
        NIGHT_FILTER = new ColorMatrixColorFilter(matrix);
    }

    public ZoomablePageView(Context context) {
        super(context);
        init(context);
    }

    public ZoomablePageView(Context context, AttributeSet attrs) {
        super(context, attrs);
        init(context);
    }

    private void init(Context context) {
        super.setScaleType(ScaleType.MATRIX);
        setImageMatrix(matrix);

        scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
            @Override
            public boolean onScaleBegin(ScaleGestureDetector detector) {
                isScaling = true;
                return true;
            }

            @Override
            public boolean onScale(ScaleGestureDetector detector) {
                float factor = detector.getScaleFactor();
                float target = currentScale * factor;
                if (target > maxScale) {
                    factor = maxScale / currentScale;
                } else if (target < minScale) {
                    factor = minScale / currentScale;
                }
                currentScale *= factor;
                matrix.postScale(factor, factor, detector.getFocusX(), detector.getFocusY());
                fixTranslation();
                setImageMatrix(matrix);
                return true;
            }

            @Override
            public void onScaleEnd(ScaleGestureDetector detector) {
                isScaling = false;
            }
        });

        gestureDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
            @Override
            public boolean onSingleTapConfirmed(MotionEvent e) {
                if (listener != null) {
                    listener.onSingleTap();
                }
                return true;
            }

            @Override
            public boolean onDoubleTap(MotionEvent e) {
                if (currentScale > minScale * 1.15f) {
                    fitToScreen();
                } else {
                    float target = 2.2f;
                    float factor = target / currentScale;
                    currentScale = target;
                    matrix.postScale(factor, factor, e.getX(), e.getY());
                    fixTranslation();
                    setImageMatrix(matrix);
                }
                return true;
            }

            @Override
            public boolean onFling(MotionEvent e1, MotionEvent e2, float velocityX, float velocityY) {
                if (currentScale <= minScale * 1.05f && e1 != null && e2 != null && listener != null) {
                    float dx = e2.getX() - e1.getX();
                    float dy = e2.getY() - e1.getY();
                    if (Math.abs(dx) > Math.abs(dy) && Math.abs(dx) > 120 && Math.abs(velocityX) > 300) {
                        if (dx < 0) {
                            listener.onSwipeNext();
                        } else {
                            listener.onSwipePrev();
                        }
                        return true;
                    }
                }
                return false;
            }
        });
    }

    public void setOnPageInteractionListener(OnPageInteractionListener listener) {
        this.listener = listener;
    }

    public void setNightMode(boolean enabled) {
        if (enabled) {
            setColorFilter(NIGHT_FILTER);
        } else {
            clearColorFilter();
        }
    }

    @Override
    public void setImageBitmap(Bitmap bm) {
        super.setImageBitmap(bm);
        fitToScreen();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        viewWidth = w;
        viewHeight = h;
        fitToScreen();
    }

    public void fitToScreen() {
        Drawable d = getDrawable();
        if (d == null || viewWidth <= 0 || viewHeight <= 0) {
            return;
        }
        float dw = d.getIntrinsicWidth();
        float dh = d.getIntrinsicHeight();
        if (dw <= 0 || dh <= 0) {
            return;
        }

        float scaleX = viewWidth / dw;
        float scaleY = viewHeight / dh;
        float scale = Math.min(scaleX, scaleY);

        matrix.reset();
        matrix.setScale(scale, scale);

        origWidth = dw * scale;
        origHeight = dh * scale;

        float dx = (viewWidth - origWidth) * 0.5f;
        float dy = (viewHeight - origHeight) * 0.5f;
        matrix.postTranslate(dx, dy);

        currentScale = 1f;
        setImageMatrix(matrix);
    }

    private void fixTranslation() {
        matrix.getValues(matrixValues);
        float transX = matrixValues[Matrix.MTRANS_X];
        float transY = matrixValues[Matrix.MTRANS_Y];

        float scaledW = origWidth * currentScale;
        float scaledH = origHeight * currentScale;

        float minX, maxX;
        if (scaledW <= viewWidth) {
            minX = maxX = (viewWidth - scaledW) * 0.5f;
        } else {
            minX = viewWidth - scaledW;
            maxX = 0f;
        }

        float minY, maxY;
        if (scaledH <= viewHeight) {
            minY = maxY = (viewHeight - scaledH) * 0.5f;
        } else {
            minY = viewHeight - scaledH;
            maxY = 0f;
        }

        float fixX = 0f;
        float fixY = 0f;
        if (transX < minX) fixX = minX - transX;
        else if (transX > maxX) fixX = maxX - transX;

        if (transY < minY) fixY = minY - transY;
        else if (transY > maxY) fixY = maxY - transY;

        if (fixX != 0f || fixY != 0f) {
            matrix.postTranslate(fixX, fixY);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        scaleDetector.onTouchEvent(event);
        gestureDetector.onTouchEvent(event);

        PointF curr = new PointF(event.getX(), event.getY());

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                lastTouch.set(curr);
                downTouch.set(curr);
                isDragging = true;
                break;

            case MotionEvent.ACTION_MOVE:
                if (isDragging && !isScaling && currentScale > minScale * 1.02f) {
                    float dx = curr.x - lastTouch.x;
                    float dy = curr.y - lastTouch.y;
                    matrix.postTranslate(dx, dy);
                    fixTranslation();
                    setImageMatrix(matrix);
                    lastTouch.set(curr);
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
            case MotionEvent.ACTION_POINTER_UP:
                isDragging = false;
                break;
        }
        return true;
    }
}
