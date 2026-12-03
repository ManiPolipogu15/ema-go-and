package com.emago.app;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.net.http.HttpResponseCache;
import android.util.LruCache;
import android.view.MotionEvent;
import android.view.View;

import java.io.File;
import java.io.IOException;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

final class StreetMapView extends View {
    interface Selection { void select(double lat, double lon); }
    private static final int TILE = 256;
    private static final String HOST = "https://tile.openstreetmap.org/";
    private static final ExecutorService NETWORK = Executors.newFixedThreadPool(2);
    private static final LruCache<String, Bitmap> CACHE = new LruCache<>(48);
    private static final Set<String> PENDING = new HashSet<>();
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final float tileSize;
    private final Selection selection;
    private double lat, lon;
    private int zoom = 14;
    private float downX, downY, previousX, previousY;
    private boolean dragged;
    private boolean loadFailed;

    StreetMapView(Context context, double lat, double lon, Selection selection) {
        super(context);
        this.lat = lat;
        this.lon = lon;
        this.selection = selection;
        tileSize = TILE * context.getResources().getDisplayMetrics().density;
        setContentDescription("Street map. Drag to move, or tap to choose a location.");
        initializeCache(context.getCacheDir());
    }

    private static synchronized void initializeCache(File folder) {
        if (HttpResponseCache.getInstalled() != null) return;
        try {
            HttpResponseCache.install(new File(folder, "emago-map-http"), 24L * 1024 * 1024);
        } catch (IOException error) {
            android.util.Log.w("EmaGo", "Map disk cache is unavailable");
        }
    }

    void zoomBy(int change) {
        zoom = Math.max(11, Math.min(18, zoom + change));
        loadFailed = false;
        invalidate();
    }

    private double world() { return (double) (1 << zoom); }
    private double x() { return (lon + 180) / 360 * world(); }
    private double y() {
        double sin = Math.sin(Math.toRadians(lat));
        return (0.5 - Math.log((1 + sin) / (1 - sin)) / (4 * Math.PI)) * world();
    }
    private double longitude(double x) { return (x / world() * 360 + 540) % 360 - 180; }
    private double latitude(double y) {
        return Math.toDegrees(Math.atan(Math.sinh(Math.PI * (1 - 2 * y / world()))));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        canvas.drawColor(0xffdce9ed);
        double left = x() - getWidth() / (2 * tileSize);
        double top = y() - getHeight() / (2 * tileSize);
        int minX = (int) Math.floor(left);
        int minY = Math.max(0, (int) Math.floor(top));
        int maxX = (int) Math.floor(left + getWidth() / tileSize);
        int maxY = Math.min((1 << zoom) - 1, (int) Math.floor(top + getHeight() / tileSize));
        for (int row = minY; row <= maxY; row++) for (int col = minX; col <= maxX; col++) {
            String key = zoom + "/" + Math.floorMod(col, 1 << zoom) + "/" + row + ".png";
            Bitmap tile = CACHE.get(key);
            if (tile == null) {
                if (!loadFailed) load(key);
            } else {
                float x = (float) ((col - left) * tileSize);
                float y = (float) ((row - top) * tileSize);
                canvas.drawBitmap(tile, null, new RectF(x, y, x + tileSize, y + tileSize), paint);
            }
        }
        paint.setColor(0xff123b5f);
        paint.setStrokeWidth(2);
        float cx = getWidth() / 2f, cy = getHeight() / 2f;
        canvas.drawLine(cx - 12, cy, cx + 12, cy, paint);
        canvas.drawLine(cx, cy - 12, cx, cy + 12, paint);
        if (loadFailed) {
            paint.setColor(Color.WHITE);
            canvas.drawRect(0, 0, getWidth(), 32 * getResources().getDisplayMetrics().density, paint);
            paint.setColor(0xff123b5f);
            paint.setTextSize(13 * getResources().getDisplayMetrics().scaledDensity);
            canvas.drawText("Some map tiles could not load.", 8, 21 * getResources().getDisplayMetrics().density, paint);
        }
    }

    private void load(String key) {
        synchronized (PENDING) {
            if (!PENDING.add(key)) return;
        }
        NETWORK.execute(() -> {
            HttpURLConnection connection = null;
            boolean loaded = false;
            try {
                if (!isAttachedToWindow()) return;
                connection = (HttpURLConnection) new URL(HOST + key).openConnection();
                connection.setConnectTimeout(8000);
                connection.setReadTimeout(8000);
                connection.setRequestProperty("User-Agent", "EmaGo-Android/1.4 (+https://ema-go.onrender.com)");
                try (java.io.InputStream input = connection.getInputStream()) {
                    Bitmap tile = BitmapFactory.decodeStream(input);
                    if (tile != null) {
                        CACHE.put(key, tile);
                        loaded = true;
                    }
                }
            } catch (IOException error) {
                android.util.Log.d("EmaGo", "Map tile could not load");
            } finally {
                if (connection != null) connection.disconnect();
                synchronized (PENDING) { PENDING.remove(key); }
                boolean success = loaded;
                post(() -> {
                    if (!success) loadFailed = true;
                    invalidate();
                });
            }
        });
    }

    @Override public boolean performClick() {
        super.performClick();
        return true;
    }

    @Override public boolean onTouchEvent(MotionEvent event) {
        float x = event.getX(), y = event.getY();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
                downX = previousX = x;
                downY = previousY = y;
                dragged = false;
                getParent().requestDisallowInterceptTouchEvent(true);
                return true;
            case MotionEvent.ACTION_MOVE:
                dragged |= Math.hypot(x - downX, y - downY) > 10;
                if (dragged) {
                    lon = longitude(x() + (previousX - x) / tileSize);
                    lat = latitude(Math.max(0, Math.min(world(), y() + (previousY - y) / tileSize)));
                    invalidate();
                }
                previousX = x;
                previousY = y;
                return true;
            case MotionEvent.ACTION_UP:
                if (!dragged) {
                    performClick();
                    selection.select(latitude(y() + (y - getHeight() / 2f) / tileSize),
                            longitude(x() + (x - getWidth() / 2f) / tileSize));
                }
                return true;
            case MotionEvent.ACTION_CANCEL:
                return true;
            default:
                return super.onTouchEvent(event);
        }
    }
}
