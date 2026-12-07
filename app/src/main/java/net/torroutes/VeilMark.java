package net.torroutes;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** The original full-color mark, fitted using the visible ribbons rather than the image edges. */
final class VeilMark extends Drawable {
    private static final int LEFT = 183;
    private static final int TOP = 73;
    private static final int RIGHT = 1328;
    private static final int BOTTOM = 916;
    static final int WIDTH = RIGHT - LEFT;
    static final int HEIGHT = BOTTOM - TOP;
    static final float CENTER_X = (LEFT + RIGHT) * 0.5f;
    static final float CENTER_Y = (TOP + BOTTOM) * 0.5f;

    private static Bitmap artwork;
    private final Bitmap bitmap;
    private final RectF imageBounds;
    private final Path ribbon = ribbonPath();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    VeilMark(Context context) {
        bitmap = artwork(context.getResources());
        imageBounds = new RectF(0, 0, bitmap.getWidth(), bitmap.getHeight());
    }

    static synchronized Bitmap artwork(Resources resources) {
        if (artwork == null) artwork = BitmapFactory.decodeResource(resources, R.drawable.veil_logo);
        return artwork;
    }

    @Override public void draw(Canvas canvas) {
        Rect bounds = getBounds();
        if (bounds.isEmpty()) return;
        float scale = Math.min(bounds.width() / (float) WIDTH, bounds.height() / (float) HEIGHT);
        int saved = canvas.save();
        canvas.translate(bounds.exactCenterX() - CENTER_X * scale, bounds.exactCenterY() - CENTER_Y * scale);
        canvas.scale(scale, scale);
        canvas.clipPath(ribbon);
        canvas.drawBitmap(bitmap, null, imageBounds, paint);
        canvas.restoreToCount(saved);
    }

    @Override public int getIntrinsicWidth() { return WIDTH; }
    @Override public int getIntrinsicHeight() { return HEIGHT; }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }

    @Override public void setAlpha(int alpha) {
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }

    // Trace the source artwork, in its bitmap coordinates. The tile's primary path uses the same contour.
    static Path ribbonPath() {
        Path path = new Path();
        path.moveTo(LEFT, TOP);
        path.lineTo(431, TOP);
        path.cubicTo(527, 73, 581, 126, 619, 207);
        path.lineTo(753, 458);
        path.lineTo(884, 210);
        path.cubicTo(919, 145, 971, 73, 1053, 73);
        path.lineTo(RIGHT, TOP);
        path.cubicTo(1289, 93, 1265, 130, 1231, 197);
        path.lineTo(906, 815);
        path.cubicTo(870, 885, 825, BOTTOM, 754, BOTTOM);
        path.cubicTo(685, 916, 635, 873, 603, 815);
        path.lineTo(277, 201);
        path.cubicTo(245, 141, 220, 96, LEFT, TOP);
        path.close();
        return path;
    }
}
