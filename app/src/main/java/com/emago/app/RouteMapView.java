package com.emago.app;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.Path;
import android.view.View;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

final class RouteMapView extends View {
    private static final int ROUTE_COLOR = 0xff123d67;
    private static final int YOUR_LOCATION_COLOR = 0xff056c42;
    private static final int OTHER_LOCATION_COLOR = 0xff962e86;

    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final List<Point> route = new ArrayList<>();
    private final List<Point> markers = new ArrayList<>();

    RouteMapView(Context context) {
        super(context);
        setBackgroundColor(0xffe7f2fa);
        setContentDescription("Journey route");
    }

    void update(JSONObject journey, JSONArray locations, JSONArray pickups) {
        route.clear();
        markers.clear();
        if (journey != null) {
            JSONArray coordinates = journey.optJSONArray("route_coordinates");
            if (coordinates != null) {
                for (int i = 0; i < coordinates.length(); i++) {
                    JSONArray pair = coordinates.optJSONArray(i);
                    if (pair != null) add(route, pair.optDouble(0), pair.optDouble(1), ROUTE_COLOR);
                }
            }
            if (route.isEmpty()) {
                add(route, journey.optDouble("pickup_lat"), journey.optDouble("pickup_lon"), ROUTE_COLOR);
                add(route, journey.optDouble("destination_lat"), journey.optDouble("destination_lon"), ROUTE_COLOR);
            }
        }
        addLocations(locations, "latitude", "longitude", "isMine");
        addLocations(pickups, "lat", "lon", "isYou");
        setContentDescription("Journey route. " + markers.size() + " location markers.");
        invalidate();
    }

    private void addLocations(JSONArray list, String latitude, String longitude, String own) {
        if (list == null) return;
        for (int i = 0; i < list.length(); i++) {
            JSONObject location = list.optJSONObject(i);
            if (location != null) add(markers, location.optDouble(latitude), location.optDouble(longitude),
                    location.optBoolean(own) ? YOUR_LOCATION_COLOR : OTHER_LOCATION_COLOR);
        }
    }

    private static void add(List<Point> points, double lat, double lon, int color) {
        if (Double.isFinite(lat) && Double.isFinite(lon)) points.add(new Point(lat, lon, color));
    }

    @Override protected void onDraw(Canvas canvas) {
        super.onDraw(canvas);
        List<Point> points = new ArrayList<>(route);
        points.addAll(markers);
        if (points.isEmpty()) return;
        double left = points.get(0).lon, right = left;
        double bottom = points.get(0).lat, top = bottom;
        for (Point point : points) {
            left = Math.min(left, point.lon);
            right = Math.max(right, point.lon);
            bottom = Math.min(bottom, point.lat);
            top = Math.max(top, point.lat);
        }
        float padding = 20 * getResources().getDisplayMetrics().density;
        if (getWidth() <= 2 * padding || getHeight() <= 2 * padding) return;
        double xCorrection = Math.max(0.01, Math.cos(Math.toRadians((top + bottom) / 2)));
        double scale = Math.min((getWidth() - 2 * padding) / Math.max(0.0001, (right - left) * xCorrection),
                (getHeight() - 2 * padding) / Math.max(0.0001, top - bottom));
        double middleLon = (left + right) / 2;
        double middleLat = (top + bottom) / 2;
        Path path = new Path();
        for (int i = 0; i < route.size(); i++) {
            Point point = route.get(i);
            float x = x(point, middleLon, scale * xCorrection), y = y(point, middleLat, scale);
            if (i == 0) path.moveTo(x, y);
            else path.lineTo(x, y);
        }
        paint.setColor(ROUTE_COLOR);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(Math.max(3, padding / 4));
        canvas.drawPath(path, paint);
        paint.setStyle(Paint.Style.FILL);
        if (!route.isEmpty()) {
            dot(canvas, route.get(0), middleLon, middleLat, scale, xCorrection, padding / 3);
            dot(canvas, route.get(route.size() - 1), middleLon, middleLat, scale, xCorrection, padding / 3);
        }
        for (Point point : markers) dot(canvas, point, middleLon, middleLat, scale, xCorrection, padding / 2);
    }

    private void dot(Canvas canvas, Point point, double lon, double lat, double scale, double correction, float radius) {
        float x = x(point, lon, scale * correction), y = y(point, lat, scale);
        paint.setColor(Color.WHITE);
        canvas.drawCircle(x, y, radius + 2, paint);
        paint.setColor(point.color);
        canvas.drawCircle(x, y, radius, paint);
    }

    private float x(Point point, double center, double scale) {
        return (float) (getWidth() / 2.0 + (point.lon - center) * scale);
    }

    private float y(Point point, double center, double scale) {
        return (float) (getHeight() / 2.0 - (point.lat - center) * scale);
    }

    private static final class Point {
        final double lat, lon;
        final int color;
        Point(double lat, double lon, int color) {
            this.lat = lat;
            this.lon = lon;
            this.color = color;
        }
    }
}
