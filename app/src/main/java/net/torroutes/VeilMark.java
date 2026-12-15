package net.torroutes;

import android.content.Context;
import android.content.res.Resources;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;

/** The illuminated ribbon mark, fitted by its visible bounds in each theme. */
final class VeilMark extends Drawable {
    private static final Rect LIGHT_ART = new Rect(163, 69, 1334, 924);
    private static final Rect TWILIGHT_ART = new Rect(147, 68, 1331, 923);
    static final int WIDTH = TWILIGHT_ART.width();
    static final int HEIGHT = TWILIGHT_ART.height();

    private static Bitmap cachedBitmap;
    private static int cachedResource;
    private final Bitmap bitmap;
    private final Rect source;
    private final RectF destination = new RectF();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);

    VeilMark(Context context, boolean light) {
        source = light ? LIGHT_ART : TWILIGHT_ART;
        int resource = light ? R.drawable.veil_mark_light : R.drawable.veil_mark_twilight;
        bitmap = artwork(context.getResources(), resource);
    }

    private static synchronized Bitmap artwork(Resources resources, int resource) {
        if (cachedBitmap == null || cachedResource != resource) {
            cachedBitmap = BitmapFactory.decodeResource(resources, resource);
            cachedResource = resource;
        }
        return cachedBitmap;
    }

    @Override protected void onBoundsChange(Rect bounds) {
        float scale = Math.min(bounds.width() / (float) source.width(), bounds.height() / (float) source.height());
        float halfWidth = source.width() * scale * .5f;
        float halfHeight = source.height() * scale * .5f;
        destination.set(bounds.exactCenterX() - halfWidth, bounds.exactCenterY() - halfHeight,
                bounds.exactCenterX() + halfWidth, bounds.exactCenterY() + halfHeight);
    }

    @Override public void draw(Canvas canvas) {
        if (!destination.isEmpty()) canvas.drawBitmap(bitmap, source, destination, paint);
    }

    @Override public int getIntrinsicWidth() { return WIDTH; }
    @Override public int getIntrinsicHeight() { return HEIGHT; }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
    @Override public int getAlpha() { return paint.getAlpha(); }

    @Override public void setAlpha(int alpha) {
        if (paint.getAlpha() == alpha) return;
        paint.setAlpha(alpha);
        invalidateSelf();
    }

    @Override public void setColorFilter(ColorFilter filter) {
        paint.setColorFilter(filter);
        invalidateSelf();
    }
}
