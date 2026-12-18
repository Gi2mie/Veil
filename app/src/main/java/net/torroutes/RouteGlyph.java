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
    static final int EDIT = 6;
    static final int DELETE = 7;
    static final int COUNTRY = 8;
    static final int COPY_OPEN = 9;
    static final int NEW_EXIT = 10;
    static final int SEARCH = 11;
    static final int ADD = 12;
    static final int PULSE = 13;
    static final int CHECK = 14;
    static final int SHIELD_CHECK = 15;
    static final int SHIELD = 16;
    static final int DEVICE = 17;
    static final int LANGUAGE = 18;
    static final int BRIDGE = 19;
    static final int LOG = 20;
    static final int DOWNLOAD = 21;
    static final int UPLOAD = 22;
    static final int GRID = 23;
    static final int SEND = 24;
    static final int LINK = 25;
    static final int CLIPBOARD = 26;
    static final int RADIO = 27;
    static final int RADIO_ON = 28;
    static final int INFO = 29;
    static final int SELECT_MANY = 30;
    static final int SCALES = 31;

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
                path.moveTo(10, 20);
                path.lineTo(10, 13.5f);
                path.lineTo(14, 13.5f);
                path.lineTo(14, 20);
                canvas.drawPath(path, paint);
                break;
            case RULES:
                canvas.drawLine(3, 5, 21, 5, paint);
                canvas.drawLine(6.5f, 11.5f, 17.5f, 11.5f, paint);
                canvas.drawLine(10, 18, 14, 18, paint);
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
            case EDIT:
                path.reset();
                path.moveTo(4, 20);
                path.lineTo(5, 15.5f);
                path.lineTo(16.5f, 4);
                path.lineTo(20, 7.5f);
                path.lineTo(8.5f, 19);
                path.close();
                canvas.drawPath(path, paint);
                canvas.drawLine(14.5f, 6, 18, 9.5f, paint);
                break;
            case DELETE:
                path.reset();
                path.moveTo(8.5f, 7);
                path.lineTo(8.5f, 4);
                path.lineTo(15.5f, 4);
                path.lineTo(15.5f, 7);
                path.moveTo(6.5f, 7);
                path.lineTo(7.5f, 20);
                path.lineTo(16.5f, 20);
                path.lineTo(17.5f, 7);
                canvas.drawPath(path, paint);
                canvas.drawLine(4.5f, 7, 19.5f, 7, paint);
                canvas.drawLine(10.25f, 10.5f, 10.5f, 16.5f, paint);
                canvas.drawLine(13.75f, 10.5f, 13.5f, 16.5f, paint);
                break;
            case COUNTRY:
            case LANGUAGE:
                canvas.drawCircle(12, 12, 8, paint);
                canvas.drawOval(8, 4, 16, 20, paint);
                canvas.drawLine(4, 12, 20, 12, paint);
                break;
            case COPY_OPEN:
                canvas.drawRoundRect(4, 9, 14.5f, 20, 1.5f, 1.5f, paint);
                path.reset();
                path.moveTo(8.5f, 9);
                path.lineTo(8.5f, 4.5f);
                path.lineTo(12, 4.5f);
                path.moveTo(14.5f, 15.5f);
                path.lineTo(19, 15.5f);
                path.lineTo(19, 12);
                path.moveTo(14.5f, 9);
                path.lineTo(20, 3.5f);
                path.lineTo(15.5f, 3.5f);
                path.moveTo(20, 3.5f);
                path.lineTo(20, 8);
                canvas.drawPath(path, paint);
                break;
            case NEW_EXIT:
                canvas.drawArc(4, 4, 20, 20, 30, 300, false, paint);
                path.reset();
                path.moveTo(19.5f, 3.5f);
                path.lineTo(19, 8);
                path.lineTo(14.5f, 8.5f);
                canvas.drawPath(path, paint);
                break;
            case SEARCH:
                canvas.drawCircle(10, 10, 5.8f, paint);
                canvas.drawLine(14.2f, 14.2f, 20.5f, 20.5f, paint);
                break;
            case ADD:
                canvas.drawLine(5, 12, 19, 12, paint);
                canvas.drawLine(12, 5, 12, 19, paint);
                break;
            case PULSE:
                line(canvas, 2, 13, 6, 13, 9, 5, 13, 20, 16, 11, 22, 11);
                break;
            case CHECK:
                line(canvas, 5, 12, 10, 17, 19, 7);
                break;
            case SHIELD:
            case SHIELD_CHECK:
                path.reset();
                path.moveTo(12, 2.8f);
                path.quadTo(9, 5.5f, 5, 5.8f);
                path.lineTo(5, 11.2f);
                path.quadTo(5, 17.5f, 12, 21);
                path.quadTo(19, 17.5f, 19, 11.2f);
                path.lineTo(19, 5.8f);
                path.quadTo(15, 5.5f, 12, 2.8f);
                path.close();
                canvas.drawPath(path, paint);
                if (symbol == SHIELD_CHECK) line(canvas, 8.8f, 11.5f, 11, 13.9f, 15.5f, 9);
                break;
            case DEVICE:
                canvas.drawRoundRect(6.5f, 3, 17.5f, 21, 2, 2, paint);
                canvas.drawPoint(12, 17.8f, paint);
                break;
            case BRIDGE:
                canvas.drawRoundRect(9.5f, 3, 14.5f, 8, 1, 1, paint);
                canvas.drawRoundRect(3, 16, 8, 21, 1, 1, paint);
                canvas.drawRoundRect(16, 16, 21, 21, 1, 1, paint);
                canvas.drawLine(12, 8, 12, 12, paint);
                line(canvas, 5.5f, 16, 5.5f, 12, 18.5f, 12, 18.5f, 16);
                break;
            case INFO:
                canvas.drawCircle(12, 12, 9, paint);
                canvas.drawLine(12, 11, 12, 16, paint);
                canvas.drawCircle(12, 7.8f, .45f, paint);
                break;
            case SELECT_MANY:
                line(canvas, 3, 6, 5, 8, 9, 4);
                line(canvas, 3, 16, 5, 18, 9, 14);
                canvas.drawLine(12, 7, 21, 7, paint);
                canvas.drawLine(12, 17, 21, 17, paint);
                break;
            case SCALES:
                canvas.drawLine(12, 3, 12, 20, paint);
                canvas.drawLine(7, 20, 17, 20, paint);
                canvas.drawLine(3, 6, 21, 6, paint);
                for (int x : new int[] {5, 19}) {
                    line(canvas, x - 3.5f, 13, x, 6, x + 3.5f, 13, x - 3.5f, 13);
                    canvas.drawArc(x - 3.5f, 10, x + 3.5f, 16, 0, 180, false, paint);
                }
                break;
            case LOG:
                canvas.drawRoundRect(5.5f, 3.5f, 18.5f, 20.5f, 1.7f, 1.7f, paint);
                for (int y = 8; y <= 16; y += 4) canvas.drawLine(9, y, 15, y, paint);
                break;
            case DOWNLOAD:
            case UPLOAD:
                line(canvas, 4, 15, 4, 20, 20, 20, 20, 15);
                canvas.drawLine(12, 3.5f, 12, 15, paint);
                if (symbol == DOWNLOAD) line(canvas, 8, 11, 12, 15, 16, 11);
                else line(canvas, 8, 7.5f, 12, 3.5f, 16, 7.5f);
                break;
            case GRID:
                for (int x = 4; x <= 13; x += 9) {
                    for (int y = 4; y <= 13; y += 9) canvas.drawRoundRect(x, y, x + 6, y + 6, 1, 1, paint);
                }
                break;
            case SEND:
                line(canvas, 3, 10, 21, 4, 15, 21, 10.5f, 14.5f, 3, 10, 21, 4, 10.5f, 14.5f);
                break;
            case LINK:
                canvas.drawArc(3, 7.5f, 11.5f, 16.5f, 50, 260, false, paint);
                canvas.drawArc(12.5f, 7.5f, 21, 16.5f, 230, 260, false, paint);
                canvas.drawLine(8, 12, 16, 12, paint);
                break;
            case CLIPBOARD:
                canvas.drawRoundRect(5, 5, 19, 21, 2, 2, paint);
                canvas.drawRoundRect(8.5f, 3, 15.5f, 7.5f, 1.5f, 1.5f, paint);
                break;
            case RADIO:
            case RADIO_ON:
                canvas.drawCircle(12, 12, 8.6f, paint);
                if (symbol == RADIO_ON) {
                    paint.setStyle(Paint.Style.FILL);
                    canvas.drawCircle(12, 12, 4.4f, paint);
                    paint.setStyle(Paint.Style.STROKE);
                }
                break;
            default:
                break;
        }
        canvas.restore();
    }

    private void line(Canvas canvas, float... points) {
        path.reset();
        path.moveTo(points[0], points[1]);
        for (int i = 2; i < points.length; i += 2) path.lineTo(points[i], points[i + 1]);
        canvas.drawPath(path, paint);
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
