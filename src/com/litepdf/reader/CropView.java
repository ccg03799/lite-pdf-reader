package com.litepdf.reader;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Matrix;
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

    private final Paint imgPaint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final Paint dimPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint linePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleFillPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint handleStrokePaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint loupeBgPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint loupeBorderPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint crossPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path quadPath = new Path();
    private final Path loupeClip = new Path();
    private final Matrix loupeMatrix = new Matrix();

    private final float handleRadius;
    private final float touchRadius;
    private final float loupeRadius;

    public CropView(Context context) {
        super(context);
        handleRadius = dp(11);
        touchRadius = dp(40);
        loupeRadius = dp(52);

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

        loupeBgPaint.setColor(Color.parseColor("#0F172A"));
        loupeBgPaint.setStyle(Paint.Style.FILL);

        loupeBorderPaint.setColor(Color.WHITE);
        loupeBorderPaint.setStrokeWidth(dp(3));
        loupeBorderPaint.setStyle(Paint.Style.STROKE);

        crossPaint.setColor(Color.parseColor("#38BDF8"));
        crossPaint.setStrokeWidth(dp(1.5f));
        crossPaint.setStyle(Paint.Style.STROKE);
    }

    private float dp(float v) {
        return TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics());
    }

    public void setBitmap(Bitmap bm) {
        this.bitmap = bm;
        computeImageRect();
        invalidate();
    }

    public void setPreviewFilter(ColorFilter cf) {
        imgPaint.setColorFilter(cf);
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

        canvas.drawBitmap(bitmap, null, imageRect, imgPaint);

        quadPath.reset();
        quadPath.moveTo(toViewX(corners[0].x), toViewY(corners[0].y));
        quadPath.lineTo(toViewX(corners[1].x), toViewY(corners[1].y));
        quadPath.lineTo(toViewX(corners[2].x), toViewY(corners[2].y));
        quadPath.lineTo(toViewX(corners[3].x), toViewY(corners[3].y));
        quadPath.close();

        canvas.save();
        Path outer = new Path();
        outer.addRect(imageRect, Path.Direction.CW);
        outer.setFillType(Path.FillType.EVEN_ODD);
        outer.addPath(quadPath);
        canvas.drawPath(outer, dimPaint);
        canvas.restore();

        canvas.drawPath(quadPath, linePaint);

        for (int i = 0; i < 4; i++) {
            float vx = toViewX(corners[i].x);
            float vy = toViewY(corners[i].y);
            float r = (i == activeIndex) ? handleRadius * 1.15f : handleRadius;
            canvas.drawCircle(vx, vy, r, handleFillPaint);
            canvas.drawCircle(vx, vy, r, handleStrokePaint);
        }

        // Draw circular magnifier loupe while dragging a corner
        if (activeIndex != -1) {
            drawLoupe(canvas, corners[activeIndex]);
        }
    }

    private void drawLoupe(Canvas canvas, PointF normCorner) {
        float vx = toViewX(normCorner.x);
        float vy = toViewY(normCorner.y);

        // Position loupe above the corner, or flip down if near the top edge
        float cx = clamp(vx, loupeRadius + dp(12), getWidth() - loupeRadius - dp(12));
        float cy = vy - loupeRadius - dp(44);
        if (cy < loupeRadius + dp(8)) {
            cy = vy + loupeRadius + dp(44);
        }

        canvas.drawCircle(cx, cy, loupeRadius, loupeBgPaint);

        canvas.save();
        loupeClip.reset();
        loupeClip.addCircle(cx, cy, loupeRadius, Path.Direction.CW);
        canvas.clipPath(loupeClip);

        float zoom = 2.2f;
        float dispScale = imageRect.width() / bitmap.getWidth();
        float totalScale = dispScale * zoom;
        float bmpX = normCorner.x * bitmap.getWidth();
        float bmpY = normCorner.y * bitmap.getHeight();

        loupeMatrix.reset();
        loupeMatrix.postScale(totalScale, totalScale);
        loupeMatrix.postTranslate(cx - bmpX * totalScale, cy - bmpY * totalScale);
        canvas.drawBitmap(bitmap, loupeMatrix, imgPaint);

        // Crosshair
        float ch = dp(12);
        canvas.drawLine(cx - ch, cy, cx + ch, cy, crossPaint);
        canvas.drawLine(cx, cy - ch, cx, cy + ch, crossPaint);
        canvas.restore();

        canvas.drawCircle(cx, cy, loupeRadius, loupeBorderPaint);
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
