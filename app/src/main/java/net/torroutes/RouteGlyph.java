package net.torroutes;

import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.drawable.Drawable;

final class RouteGlyph extends Drawable {
    static final int POWER = 0;
    static final int HOME = 1;
    static final int RULES = 2;
    static final int ROUTES = 3;
    static final int SETTINGS = 4;
    static final int CHEVRON = 5;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final Path path = new Path();
    private final int symbol;
    private final int size;

    RouteGlyph(int symbol, int color, int size) {
        this.symbol = symbol;
        this.size = size;
        paint.setColor(color);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(1.65f);
        paint.setStrokeCap(Paint.Cap.ROUND);
        paint.setStrokeJoin(Paint.Join.ROUND);
        setBounds(0, 0, size, size);
    }

    @Override public void draw(Canvas canvas) {
        canvas.save();
        canvas.translate(getBounds().left, getBounds().top);
        canvas.scale(getBounds().width() / 24f, getBounds().height() / 24f);
        switch (symbol) {
            case POWER:
                canvas.translate(0, 0.75f);
                canvas.drawArc(4, 4, 20, 20, -48, 276, false, paint);
                canvas.drawLine(12, 2.5f, 12, 12, paint);
                break;
            case HOME:
                path.reset();
                path.moveTo(3, 11);
                path.lineTo(12, 3);
                path.lineTo(21, 11);
                path.moveTo(5.5f, 9);
                path.lineTo(5.5f, 20);
                path.lineTo(18.5f, 20);
                path.lineTo(18.5f, 9);
                canvas.drawPath(path, paint);
                break;
            case RULES:
                canvas.drawRoundRect(4, 3.5f, 20, 20.5f, 3, 3, paint);
                for (int y = 8; y <= 16; y += 4) canvas.drawLine(8, y, 16, y, paint);
                break;
            case ROUTES:
                canvas.drawCircle(5, 17.5f, 2, paint);
                canvas.drawCircle(19, 6.5f, 2, paint);
                path.reset();
                path.moveTo(7, 17.5f);
                path.cubicTo(17, 17.5f, 7, 6.5f, 17, 6.5f);
                canvas.drawPath(path, paint);
                break;
            case SETTINGS:
                canvas.drawLine(4, 6, 20, 6, paint);
                canvas.drawLine(4, 12, 20, 12, paint);
                canvas.drawLine(4, 18, 20, 18, paint);
                canvas.drawLine(8, 3.5f, 8, 8.5f, paint);
                canvas.drawLine(15.5f, 9.5f, 15.5f, 14.5f, paint);
                canvas.drawLine(10.5f, 15.5f, 10.5f, 20.5f, paint);
                break;
            case CHEVRON:
                path.reset();
                path.moveTo(9, 6);
                path.lineTo(15, 12);
                path.lineTo(9, 18);
                canvas.drawPath(path, paint);
                break;
            default:
                break;
        }
        canvas.restore();
    }

    @Override public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getIntrinsicWidth() { return size; }
    @Override public int getIntrinsicHeight() { return size; }
}
