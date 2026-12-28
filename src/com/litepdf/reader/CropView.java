package com.litepdf.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.RectF;
import android.util.TypedValue;
import android.view.MotionEvent;
import android.view.View;

public class CropView extends View {

    private Bitmap bitmap;
    private final RectF imageRect = new RectF();
    private final PointF[] corners = SmartCropDetector.defaultCorners();
    private int activeIndex = -1;

    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path quadPath = new Path();
    private final float handleRadius;
    private final float touchRadius;

    public CropView(Context context) {
        super(context);
        handleRadius = dp(11);
        touchRadius = dp(38);

        dimPaint.setColor(Color.parseColor("#88000000"));
        dimPaint.setStyle(Paint.Style.FILL);

        linePaint.setColor(Color.parseColor("#38BDF8"));
        linePaint.setStrokeWidth(dp(2.5f));
        linePaint.setStyle(Paint.Style.STROKE);

        handleFillPaint.setColor(Color.parseColor("#0284C7"));
        handleFillPaint.setStyle(Paint.Style.FILL);

        handleStrokePaint.setColor(Color.WHITE);
        handleStrokePaint.setStrokeWidth(dp(2.5f));
        handleStrokePaint.setStyle(Paint.Style.STROKE);
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    public void setBitmap(Bitmap bm) {
        this.bitmap = bm;
        computeImageRect();
        invalidate();
    }

    public void setCorners(PointF[] normCorners) {
        if (normCorners == null || normCorners.length != 4) return;
        for (int i = 0; i < 4; i++) {
            corners[i] = new PointF(
                    clamp(normCorners[i].x, 0f, 1f),
                    clamp(normCorners[i].y, 0f, 1f));
        }
        invalidate();
    }

    public PointF[] getCorners() {
        PointF[] copy = new PointF[4];
        for (int i = 0; i < 4; i++) {
            copy[i] = new PointF(corners[i].x, corners[i].y);
        }
        return copy;
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        super.onSizeChanged(w, h, oldw, oldh);
        computeImageRect();
    }

    private void computeImageRect() {
        if (bitmap == null || getWidth() <= 0 || getHeight() <= 0) {
            imageRect.setEmpty();
            return;
        }
        float pad = dp(18);
        float availW = Math.max(1f, getWidth() - pad * 2f);
        float availH = Math.max(1f, getHeight() - pad * 2f);
        float bw = bitmap.getWidth();
        float bh = bitmap.getHeight();
        float scale = Math.min(availW / bw, availH / bh);
        float drawW = bw * scale;
        float drawH = bh * scale;
        float left = (getWidth() - drawW) * 0.5f;
        float top = (getHeight() - drawH) * 0.5f;
        imageRect.set(left, top, left + drawW, top + drawH);
    }

    private float toViewX(float nx) {
        return imageRect.left + nx * imageRect.width();
    }

    private float toViewY(float ny) {
        return imageRect.top + ny * imageRect.height();
    }

    @Override
    protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(Color.parseColor("#0F172A"));
        if (bitmap == null || imageRect.isEmpty()) return;

        canvas.drawBitmap(bitmap, null, imageRect, null);

        // Build quad path in view coordinates
        quadPath.reset();
        quadPath.moveTo(toViewX(corners[0].x), toViewY(corners[0].y));
        quadPath.lineTo(toViewX(corners[1].x), toViewY(corners[1].y));
        quadPath.lineTo(toViewX(corners[2].x), toViewY(corners[2].y));
        quadPath.lineTo(toViewX(corners[3].x), toViewY(corners[3].y));
        quadPath.close();

        // Dim area outside the quad
        canvas.save();
        Path outer = new Path();
        outer.addRect(imageRect, Path.Direction.CW);
        outer.setFillType(Path.FillType.EVEN_ODD);
        outer.addPath(quadPath);
        canvas.drawPath(outer, dimPaint);
        canvas.restore();

        // Border lines
        canvas.drawPath(quadPath, linePaint);

        // Draggable corner handles
        for (int i = 0; i < 4; i++) {
            float vx = toViewX(corners[i].x);
            float vy = toViewY(corners[i].y);
            float r = (i == activeIndex) ? handleRadius * 1.25f : handleRadius;
            canvas.drawCircle(vx, vy, r, handleFillPaint);
            canvas.drawCircle(vx, vy, r, handleStrokePaint);
        }
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        if (imageRect.isEmpty()) return false;
        float x = event.getX();
        float y = event.getY();

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                activeIndex = findNearestCorner(x, y);
                if (activeIndex != -1) {
                    invalidate();
                    return true;
                }
                return false;

            case MotionEvent.ACTION_MOVE:
                if (activeIndex != -1) {
                    float nx = clamp((x - imageRect.left) / imageRect.width(), 0f, 1f);
                    float ny = clamp((y - imageRect.top) / imageRect.height(), 0f, 1f);
                    corners[activeIndex].set(nx, ny);
                    invalidate();
                    return true;
                }
                break;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_CANCEL:
                activeIndex = -1;
                invalidate();
                return true;
        }
        return super.onTouchEvent(event);
    }

    private int findNearestCorner(float x, float y) {
        int best = -1;
        float bestDist = touchRadius;
        for (int i = 0; i < 4; i++) {
            float dx = x - toViewX(corners[i].x);
            float dy = y - toViewY(corners[i].y);
            float d = (float) Math.sqrt(dx * dx + dy * dy);
            if (d < bestDist) {
                bestDist = d;
                best = i;
            }
        }
        return best;
    }

    private float clamp(float val, float min, float max) {
        return Math.max(min, Math.min(max, val));
    }
}
