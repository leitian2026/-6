package com.duokai.webview;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** 用 Canvas 画的线条图标（按 24×24 网格缩放），和知文一致。只在视图重绘时画。 */
class Icons extends Drawable {
    static final int BACK = 0, FORWARD = 1, HOME = 2, REFRESH = 3, MORE = 4, ADD = 5, CLOSE = 6;

    private final int kind, size;
    private final Paint stroke = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Paint fill = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final RectF arc = new RectF(5, 5, 19, 19);

    Icons(int kind, int color, int size) {
        this.kind = kind;
        this.size = size;
        stroke.setStyle(Paint.Style.STROKE);
        stroke.setStrokeCap(Paint.Cap.ROUND);
        stroke.setStrokeJoin(Paint.Join.ROUND);
        stroke.setStrokeWidth(2);
        stroke.setColor(color);
        fill.setColor(color);
    }

    @Override
    public void draw(Canvas canvas) {
        float width = getBounds().width(), height = getBounds().height();
        float s = Math.min(width, height) / 24f;
        canvas.save();
        canvas.translate(getBounds().left + (width - 24 * s) / 2, getBounds().top + (height - 24 * s) / 2);
        canvas.scale(s, s);
        path.reset();
        switch (kind) {
            case BACK:
                path.moveTo(15, 5);
                path.lineTo(8, 12);
                path.lineTo(15, 19);
                canvas.drawPath(path, stroke);
                break;
            case FORWARD:
                path.moveTo(9, 5);
                path.lineTo(16, 12);
                path.lineTo(9, 19);
                canvas.drawPath(path, stroke);
                break;
            case HOME:
                path.moveTo(3.5f, 11.5f);
                path.lineTo(12, 4);
                path.lineTo(20.5f, 11.5f);
                path.moveTo(6, 10);
                path.lineTo(6, 20);
                path.lineTo(18, 20);
                path.lineTo(18, 10);
                canvas.drawPath(path, stroke);
                break;
            case REFRESH:
                canvas.drawArc(arc, 30, 300, false, stroke);
                path.moveTo(19.7f, 11.3f);
                path.lineTo(20.6f, 6.1f);
                path.lineTo(14.7f, 9.5f);
                path.close();
                canvas.drawPath(path, fill);
                break;
            case MORE:
                canvas.drawCircle(12, 5.5f, 1.9f, fill);
                canvas.drawCircle(12, 12, 1.9f, fill);
                canvas.drawCircle(12, 18.5f, 1.9f, fill);
                break;
            case ADD:
                canvas.drawLine(12, 5, 12, 19, stroke);
                canvas.drawLine(5, 12, 19, 12, stroke);
                break;
            default:
                canvas.drawLine(6, 6, 18, 18, stroke);
                canvas.drawLine(18, 6, 6, 18, stroke);
        }
        canvas.restore();
    }

    @Override
    public int getIntrinsicWidth() {
        return size;
    }

    @Override
    public int getIntrinsicHeight() {
        return size;
    }

    @Override
    public void setAlpha(int alpha) {
        stroke.setAlpha(alpha);
        fill.setAlpha(alpha);
    }

    @Override
    public void setColorFilter(ColorFilter filter) {
        stroke.setColorFilter(filter);
        fill.setColorFilter(filter);
    }

    @Override
    public int getOpacity() {
        return PixelFormat.TRANSLUCENT;
    }
}
