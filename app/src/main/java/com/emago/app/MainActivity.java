package com.emago.app;

import android.Manifest;
import android.app.Activity;
import android.app.AlertDialog;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.content.res.ColorStateList;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.RippleDrawable;
import android.view.Gravity;
import android.location.Location;
import android.location.LocationListener;
import android.location.LocationManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.InputType;
import android.view.View;
import android.view.WindowManager;
import android.widget.*;
import org.json.*;
import java.net.*;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.*;

public final class MainActivity extends Activity {
    private final ExecutorService requests = Executors.newSingleThreadExecutor();
    private final ExecutorService placeRequests = Executors.newSingleThreadExecutor();
    private final java.util.concurrent.atomic.AtomicInteger placeRevision = new java.util.concurrent.atomic.AtomicInteger();
    private Runnable pendingPlaceSearch;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private LinearLayout screen;
    private TextView status;
    private volatile String token;
    private volatile JSONObject credentials;
    private SessionStorage sessionStorage;
    private LocationListener listener;
    private LocationManager location;
    private static final int PICKUP_PERMISSION = 12;
    private static final int NAVY = Color.rgb(16, 36, 64);
    private static final int GREEN = 0xff087751;
    private static final int INK = 0xff132d47;
    private static final int MUTED = 0xff48647c;
    private static final int BACKGROUND = 0xffedf4fb;
    private static final int BORDER = 0xffc9dceb;
    private static final int SOFT = 0xffe4f0f9;
    private boolean welcomeTheme;

    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        location = getSystemService(LocationManager.class);
        getWindow().setStatusBarColor(NAVY);
        getWindow().setNavigationBarColor(NAVY);
        sessionStorage = new SessionStorage(this);
        restoreSession();
    }

    private void restoreSession() {
        if (!sessionStorage.hasSession()) {
            welcomeScreen();
            return;
        }
        page("Restoring your session");
        status.setText("Connecting to EmaGo…");
        String identity = java.util.UUID.randomUUID().toString();
        token = identity;
        requests.execute(() -> {
            try {
                try {
                    credentials = sessionStorage.read();
                } catch (Exception invalidStorage) {
                    throw new ApiFailure(401, "Please sign in again.");
                }
                accessFor(identity);
                onUi(() -> { if (identity.equals(token)) home(); });
            } catch (Exception error) {
                onUi(() -> {
                    if (!identity.equals(token)) return;
                    if (error instanceof ApiFailure && ((ApiFailure) error).status == 401) {
                        forgetSession();
                        signInScreen();
                        status.setText("Your session ended. Please sign in again.");
                    } else {
                        status.setText("Could not reconnect. Your saved session is still available.");
                        secondaryAction("Try again", v -> restoreSession());
                        secondaryAction("Sign out", v -> signOut());
                    }
                });
            }
        });
    }

    private void saveCredentials(JSONObject result) throws JSONException {
        JSONObject session = new JSONObject().put("access_token", result.getString("access_token"))
                .put("refresh_token", result.getString("refresh_token"))
                .put("expires_at", result.optLong("expires_at",
                        System.currentTimeMillis() / 1000L + result.optLong("expires_in", 3600)));
        if (session.getString("access_token").isEmpty() || session.getString("refresh_token").isEmpty()) {
            throw new JSONException("Sign-in did not return a session.");
        }
        credentials = session;
        try {
            sessionStorage.save(session);
        } catch (Exception error) {
            android.util.Log.w("EmaGo", "Unable to save a session using Android Keystore");
        }
    }

    private String accessFor(String identity) throws IOException, JSONException {
        JSONObject session = credentials;
        if (identity == null || !identity.equals(token) || session == null) throw new ApiFailure(401, "Session ended.");
        if (session.getLong("expires_at") > System.currentTimeMillis() / 1000L + 75) {
            return session.getString("access_token");
        }
        JSONObject refreshed;
        try {
            refreshed = call(BuildConfig.SUPABASE_URL, "/auth/v1/token?grant_type=refresh_token",
                    BuildConfig.SUPABASE_ANON_KEY, null,
                    new JSONObject().put("refresh_token", session.getString("refresh_token")));
        } catch (ApiFailure error) {
            if (error.status == 400 || error.status == 401 || error.status == 403)
                throw new ApiFailure(401, "Session ended.");
            throw error;
        }
        if (!identity.equals(token)) throw new ApiFailure(401, "Session ended.");
        saveCredentials(refreshed);
        return credentials.getString("access_token");
    }

    private void forgetSession() {
        token = null;
        credentials = null;
        sessionStorage.clear();
    }

    private void page(String title) {
        page(title, null);
    }

    private void page(String title, String tab) {
        cancelPlaceSearch();
        leaveTracking();
        welcomeTheme = title == null;
        ScrollView scroll = new ScrollView(this);
        scroll.setClipToPadding(false);
        scroll.setVerticalScrollBarEnabled(false);
        screen = new LinearLayout(this);
        screen.setOrientation(LinearLayout.VERTICAL);
        screen.setPadding(dp(20), dp(tab == null ? 24 : 14), dp(20), dp(24));
        screen.setBackgroundColor(welcomeTheme ? NAVY : BACKGROUND);
        scroll.setFillViewport(true);
        scroll.addView(screen);
        LinearLayout shell = new LinearLayout(this);
        shell.setOrientation(LinearLayout.VERTICAL);
        shell.setBackgroundColor(welcomeTheme ? NAVY : BACKGROUND);
        shell.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));
        if (tab != null) shell.addView(mainNavigation(tab), new LinearLayout.LayoutParams(-1, -2));
        shell.setOnApplyWindowInsetsListener((view, insets) -> {
            if (android.os.Build.VERSION.SDK_INT >= 35) {
                android.graphics.Insets safe = insets.getInsets(android.view.WindowInsets.Type.systemBars()
                        | android.view.WindowInsets.Type.displayCutout());
                android.graphics.Insets keyboard = insets.getInsets(android.view.WindowInsets.Type.ime());
                view.setPadding(safe.left, safe.top, safe.right, Math.max(safe.bottom, keyboard.bottom));
            }
            return insets;
        });
        getWindow().getDecorView().setSystemUiVisibility(welcomeTheme ? 0
                : View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR | View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR);
        getWindow().setStatusBarColor(welcomeTheme ? NAVY : BACKGROUND);
        getWindow().setNavigationBarColor(welcomeTheme ? NAVY : Color.WHITE);
        setContentView(shell);
        shell.requestApplyInsets();
        if (title == null) return;
        addWordmark(25, Gravity.START);
        TextView heading = text(title, 28);
        heading.setLetterSpacing(-0.035f);
        heading.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        status = text("", 15);
        status.setAccessibilityLiveRegion(View.ACCESSIBILITY_LIVE_REGION_POLITE);
        TextView notice = status;
        notice.setVisibility(View.GONE);
        notice.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                notice.setVisibility(text.length() == 0 ? View.GONE : View.VISIBLE);
            }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
    }

    private LinearLayout mainNavigation(String active) {
        LinearLayout bar = new LinearLayout(this);
        bar.setBackgroundColor(Color.WHITE);
        bar.setElevation(dp(5));
        bar.setPadding(dp(8), dp(5), dp(8), dp(5));
        addTab(bar, "Home", active, this::home);
        addTab(bar, "My Rides", active, this::myRides);
        addTab(bar, "History", active, () -> history(false));
        addTab(bar, "You", active, this::account);
        return bar;
    }

    private void addTab(LinearLayout bar, String label, String active, Runnable open) {
        boolean selected = label.equals(active);
        Button tab = new Button(this);
        tab.setText(label);
        tab.setAllCaps(false);
        tab.setTextSize(13);
        tab.setTypeface(Typeface.DEFAULT, selected ? Typeface.BOLD : Typeface.NORMAL);
        tab.setTextColor(selected ? GREEN : MUTED);
        String icon = "Home".equals(label) ? "home" : "My Rides".equals(label) ? "rides"
                : "History".equals(label) ? "history" : "you";
        int iconId = getResources().getIdentifier("nav_" + icon, "drawable", getPackageName());
        android.graphics.drawable.Drawable glyph = getDrawable(iconId);
        if (glyph != null) {
            glyph.setTint(selected ? GREEN : MUTED);
            tab.setCompoundDrawablesWithIntrinsicBounds(null, glyph, null, null);
            tab.setCompoundDrawablePadding(dp(3));
        }
        tab.setSelected(selected);
        tab.setMinHeight(dp(48));
        tab.setMinimumWidth(0);
        tab.setPadding(dp(2), dp(5), dp(2), dp(3));
        tab.setBackground(new RippleDrawable(ColorStateList.valueOf(0x33ffffff),
                panelFill(selected ? 0xffd9f1e8 : Color.WHITE, false), null));
        tab.setOnClickListener(v -> { if (!selected) open.run(); });
        LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -2, 1);
        slot.setMargins(dp(2), 0, dp(2), 0);
        bar.addView(tab, slot);
    }

    private GradientDrawable panelFill(int color, boolean outlined) {
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(color);
        fill.setCornerRadius(dp(14));
        if (outlined) fill.setStroke(dp(1), BORDER);
        return fill;
    }

    private void welcomeScreen() {
        page(null);
        screen.setGravity(Gravity.CENTER);
        TextView greeting = text("Welcome to", 23);
        greeting.setGravity(Gravity.CENTER);
        greeting.setTextColor(Color.rgb(192, 215, 234));
        addWordmark(56, Gravity.CENTER);
        TextView tagline = text("Share rides. Split fares. Travel together.", 17);
        tagline.setGravity(Gravity.CENTER);
        tagline.setTextColor(Color.rgb(221, 235, 246));
        tagline.setPadding(0, dp(12), 0, dp(20));
        Button signIn = button("Sign in", v -> signInScreen());
        LinearLayout.LayoutParams action = (LinearLayout.LayoutParams) signIn.getLayoutParams();
        action.width = dp(240);
        action.gravity = Gravity.CENTER;
        signIn.setLayoutParams(action);
        secondaryAction("Sign up", v -> signUpScreen());
        secondaryAction("About EmaGo", v -> aboutApp(false));
    }

    private void aboutApp(boolean signedIn) {
        page("About EmaGo");
        text("Share rides. Split fares. Travel together.", 21);
        text("EmaGo helps people heading in the same direction find each other, agree on a pickup and coordinate a shared cab.", 16);
        infoCard("plan", "Choose a route", "Set your pickup and destination, then find available journeys.");
        infoCard("meet", "Connect and agree", "Send a ride request, choose where to meet and agree how to split the fare.");
        infoCard("fare", "Travel together", "Arrange your cab, follow the route and confirm when the journey ends.");
        secondaryAction("Privacy Policy", v -> openPublicPage("privacy-policy"));
        secondaryAction("Terms of Use", v -> openPublicPage("terms-of-use"));
        secondaryAction(signedIn ? "Back to You" : "Back to Welcome", v -> {
            if (signedIn) account(); else welcomeScreen();
        });
    }

    private void infoCard(String image, String title, String description) {
        card(() -> {
            ImageView illustration = new ImageView(this);
            illustration.setImageResource(getResources().getIdentifier("info_" + image, "drawable", getPackageName()));
            illustration.setScaleType(ImageView.ScaleType.CENTER_CROP);
            illustration.setBackground(panelFill(SOFT, false));
            illustration.setClipToOutline(true);
            screen.addView(illustration, new LinearLayout.LayoutParams(-1, dp(150)));
            headingLine(title);
            text(description, 15).setTextColor(MUTED);
        });
    }

    private void openPublicPage(String page) {
        android.net.Uri link = android.net.Uri.parse("https://ema-go.onrender.com/#info/" + page);
        try {
            startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW, link));
        } catch (android.content.ActivityNotFoundException missing) {
            status.setText("A browser is needed to open this page.");
        }
    }

    private void signUpScreen() {
        page("Create your EmaGo account");
        EditText name = field("Full name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        EditText email = field("Email address", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText phone = field("Indian mobile number (+91)", InputType.TYPE_CLASS_PHONE);
        text("Gender", 15);
        Spinner gender = select(new String[]{"Select gender", "Male", "Female"});
        EditText password = field("Password (at least 8 characters)", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        EditText confirm = field("Confirm password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        CheckBox notice = new CheckBox(this);
        notice.setTextColor(INK);
        notice.setButtonTintList(ColorStateList.valueOf(GREEN));
        notice.setText("I understand that EmaGo helps coordinate shared journeys and requires account verification.");
        screen.addView(notice);
        LinearLayout target = screen;
        button("Create account", v -> {
            String fullName = name.getText().toString().trim();
            String address = email.getText().toString().trim();
            String mobile = phone.getText().toString().replaceAll("[ ()-]", "");
            if (mobile.startsWith("+91")) mobile = mobile.substring(3);
            String secret = password.getText().toString();
            int genderIndex = gender.getSelectedItemPosition();
            if (fullName.length() < 2 || !android.util.Patterns.EMAIL_ADDRESS.matcher(address).matches()
                    || !mobile.matches("[6-9][0-9]{9}") || genderIndex < 1) {
                status.setText("Enter your name, valid email, Indian mobile number and gender.");
                return;
            }
            if (secret.length() < 8 || !secret.equals(confirm.getText().toString())) {
                status.setText("Use matching passwords with at least 8 characters.");
                return;
            }
            if (!notice.isChecked()) {
                status.setText("Please acknowledge the registration notice.");
                return;
            }
            String phoneNumber = "+91" + mobile;
            v.setEnabled(false);
            status.setText("Creating your account…");
            requests.execute(() -> {
                try {
                    JSONObject metadata = new JSONObject().put("full_name", fullName)
                            .put("gender", genderIndex == 1 ? "male" : "female")
                            .put("gender_confirmed", true).put("phone_number", phoneNumber);
                    JSONObject body = new JSONObject().put("email", address).put("password", secret)
                            .put("data", metadata);
                    call(BuildConfig.SUPABASE_URL,
                            "/auth/v1/signup?redirect_to=https%3A%2F%2Fema-go.onrender.com",
                            BuildConfig.SUPABASE_ANON_KEY, null, body);
                    onUi(() -> {
                        if (screen != target) return;
                        signInScreen();
                        status.setText("If registration is available for this address, check your inbox for a verification link.");
                    });
                } catch (IOException | JSONException error) {
                    onUi(() -> {
                        if (screen != target) return;
                        v.setEnabled(true);
                        status.setText(error.getMessage() != null && error instanceof ApiFailure
                                ? error.getMessage() : "Could not create your account. Try again.");
                    });
                }
            });
        });
        secondaryAction("Already have an account? Sign in", v -> signInScreen());
        secondaryAction("Back to Welcome", v -> welcomeScreen());
    }

    private void addWordmark(int size, int gravity) {
        LinearLayout brand = new LinearLayout(this);
        brand.setOrientation(LinearLayout.HORIZONTAL);
        brand.setGravity(gravity | Gravity.CENTER_VERTICAL);
        brand.setBaselineAligned(false);
        brand.setContentDescription("Ema Go");
        brand.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
        brand.setPadding(0, dp(4), 0, dp(10));
        TextView letters = new TextView(this);
        letters.setText(android.text.Html.fromHtml("Ema<font color='#42D8DF'>G</font>", android.text.Html.FROM_HTML_MODE_LEGACY));
        letters.setTextColor(welcomeTheme ? 0xffedf5ff : INK);
        letters.setTextSize(size);
        letters.setTypeface(Typeface.create("sans-serif-black", Typeface.NORMAL));
        letters.setLetterSpacing(-0.045f);
        letters.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        brand.addView(letters);
        ImageView routeO = new ImageView(this);
        int routeHeight = Math.round(size * getResources().getDisplayMetrics().scaledDensity * 0.85f);
        int logo = getResources().getIdentifier("emago_route_o", "drawable", getPackageName());
        routeO.setImageResource(logo);
        routeO.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);
        brand.addView(routeO, new LinearLayout.LayoutParams(Math.round(routeHeight * 0.8f), routeHeight));
        screen.addView(brand, new LinearLayout.LayoutParams(-1, -2));
    }

    private int dp(int n) { return Math.round(n * getResources().getDisplayMetrics().density); }

    private TextView text(String value, int size) {
        TextView view = new TextView(this);
        view.setText(value);
        view.setTextSize(size);
        view.setTextColor(welcomeTheme ? Color.WHITE : INK);
        view.setPadding(0, dp(7), 0, dp(7));
        screen.addView(view);
        return view;
    }

    private Button button(String label, View.OnClickListener click) {
        Button view = new Button(this);
        view.setText(label);
        view.setAllCaps(false);
        view.setOnClickListener(click);
        view.setTextColor(Color.WHITE);
        view.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        view.setMinHeight(dp(48));
        GradientDrawable fill = new GradientDrawable();
        fill.setColor(GREEN);
        fill.setCornerRadius(dp(14));
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x30000000), fill, null));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(10);
        screen.addView(view, layout);
        return view;
    }

    private EditText field(String label, int type) {
        EditText view = new EditText(this);
        view.setHint(label);
        view.setContentDescription(label);
        view.setInputType(type);
        view.setSingleLine();
        view.setTextColor(INK);
        view.setHintTextColor(MUTED);
        view.setTypeface(Typeface.DEFAULT);
        view.setMinHeight(dp(52));
        view.setPadding(dp(14), dp(8), dp(14), dp(8));
        view.setBackground(panelFill(Color.WHITE, true));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(10);
        screen.addView(view, layout);
        return view;
    }

    private void signInScreen() {
        page("Sign in");
        LinearLayout loginScreen = screen;
        EditText email = field("Email address", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_EMAIL_ADDRESS);
        EditText password = field("Password", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        Button submit = button("Sign in", v -> {
            String address = email.getText().toString().trim();
            String secret = password.getText().toString();
            if (address.isEmpty() || secret.isEmpty()) {
                status.setText("Enter your email and password.");
                return;
            }
            v.setEnabled(false);
            status.setText("Signing in…");
            requests.execute(() -> {
                try {
                    JSONObject body = new JSONObject().put("email", address).put("password", secret);
                    JSONObject result = call(BuildConfig.SUPABASE_URL, "/auth/v1/token?grant_type=password",
                        BuildConfig.SUPABASE_ANON_KEY, null, body);
                    onUi(() -> {
                        if (screen != loginScreen) return;
                        try {
                            saveCredentials(result);
                            token = java.util.UUID.randomUUID().toString();
                            home();
                        } catch (JSONException failure) {
                            v.setEnabled(true);
                            status.setText("Sign-in did not return a session. Try again.");
                        }
                    });
                } catch (Exception failure) {
                    onUi(() -> {
                        if (screen != loginScreen) return;
                        status.setText(failure instanceof ApiFailure && ((ApiFailure) failure).status == 400
                            ? "Sign-in failed. Check your email and password." : "Could not sign in. Try again.");
                        v.setEnabled(true);
                    });
                }
            });
        });
        if (BuildConfig.SUPABASE_URL.isEmpty() || BuildConfig.SUPABASE_ANON_KEY.isEmpty()
                || BuildConfig.EMA_API_URL.isEmpty()) {
            status.setText("This build needs Ema Go server settings.");
            submit.setEnabled(false);
        }
    }

    private JSONObject pickupPoint;
    private JSONObject destinationPoint;
    private String matchingJourney;
    private JSONArray matches;
    private JSONObject matchRoute;
    private int minimumMatch;
    private boolean verifiedOnly;
    private final java.util.Set<String> sentRequests = new java.util.HashSet<>();

    private void home() {
        page("Find a Ride", "Home");
        text("Plan a shared journey in Bengaluru", 15).setTextColor(MUTED);
        card(() -> {
        placePicker("Pickup", pickupPoint, true);
        placePicker("Destination", destinationPoint, false);
        Button search = button("Find available journeys", v -> findMatches());
        int[][] states = {new int[]{-android.R.attr.state_enabled}, new int[]{}};
        android.graphics.drawable.StateListDrawable searchBackground = new android.graphics.drawable.StateListDrawable();
        searchBackground.addState(states[0], panelFill(0xffdce7ef, false));
        searchBackground.addState(states[1], new RippleDrawable(ColorStateList.valueOf(0x30000000),
                panelFill(GREEN, false), null));
        search.setBackground(searchBackground);
        search.setTextColor(new ColorStateList(states, new int[]{MUTED, Color.WHITE}));
        search.setEnabled(pickupPoint != null && destinationPoint != null);
        if (!search.isEnabled()) {
            TextView hint = text("Select both locations to search.", 13);
            hint.setTextColor(MUTED);
        }
        });
        headingLine("Explore");
        compactActions("Nearby rides", () -> showNearby(null), "Saved routes", () -> history(true));
    }

    private void compactActions(String first, Runnable firstAction, String second, Runnable secondAction) {
        LinearLayout row = new LinearLayout(this);
        for (int i = 0; i < 2; i++) {
            boolean leading = i == 0;
            Button item = new Button(this);
            item.setText(leading ? first : second);
            item.setAllCaps(false);
            item.setTextColor(INK);
            item.setMinimumWidth(0);
            item.setMinHeight(dp(48));
            item.setPadding(dp(6), dp(4), dp(6), dp(4));
            item.setBackground(new RippleDrawable(ColorStateList.valueOf(0x18087351),
                    panelFill(Color.WHITE, true), null));
            item.setOnClickListener(v -> { if (leading) firstAction.run(); else secondAction.run(); });
            LinearLayout.LayoutParams slot = new LinearLayout.LayoutParams(0, -2, 1);
            slot.setMargins(dp(leading ? 0 : 4), dp(6), dp(leading ? 4 : 0), dp(6));
            row.addView(item, slot);
        }
        screen.addView(row);
    }

    private void placePicker(String label, JSONObject point, boolean pickup) {
        TextView caption = text(label, 14);
        caption.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
        caption.setTextColor(MUTED);
        caption.setPadding(dp(2), dp(12), 0, dp(5));
        String value = point == null ? "Choose " + label.toLowerCase(java.util.Locale.ROOT) : point.optString("label");
        Button field = secondaryAction(value, v -> choosePlace(pickup));
        field.setContentDescription(label + ": " + value);
        field.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
        field.setPadding(dp(16), dp(8), dp(16), dp(8));
        LinearLayout.LayoutParams row = (LinearLayout.LayoutParams) field.getLayoutParams();
        row.topMargin = 0;
        field.setLayoutParams(row);
    }

    private Button secondaryAction(String label, View.OnClickListener action) {
        Button view = button(label, action);
        view.setTextColor(welcomeTheme ? Color.WHITE : INK);
        view.setBackground(new RippleDrawable(ColorStateList.valueOf(0x22ffffff),
                panelFill(welcomeTheme ? 0xff1c3a59 : Color.WHITE, !welcomeTheme), null));
        return view;
    }

    private void signOut() {
        stopLocation();
        leaveTracking();
        forgetSession();
        pickupPoint = destinationPoint = null;
        matches = null;
        matchRoute = null;
        sentRequests.clear();
        matchingJourney = null;
        welcomeScreen();
    }

    private void choosePlace(boolean pickup) {
        page(pickup ? "Choose pickup" : "Choose destination");
        EditText query = field("Search Bengaluru locations", InputType.TYPE_CLASS_TEXT);
        query.setImeOptions(android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH);
        LinearLayout results = new LinearLayout(this);
        results.setOrientation(LinearLayout.VERTICAL);
        Button search = button("Search places", v -> searchPlaces(query, results, pickup, true));
        query.setOnEditorActionListener((v, action, event) -> {
            if (action != android.view.inputmethod.EditorInfo.IME_ACTION_SEARCH) return false;
            search.performClick();
            return true;
        });
        screen.addView(results);
        query.addTextChangedListener(new android.text.TextWatcher() {
            @Override public void beforeTextChanged(CharSequence text, int start, int count, int after) {}
            @Override public void onTextChanged(CharSequence text, int start, int before, int count) {
                cancelPlaceSearch();
                results.removeAllViews();
                status.setText("");
                int length = text.toString().trim().length();
                if (length >= 3 && length <= 150) {
                    pendingPlaceSearch = () -> searchPlaces(query, results, pickup, false);
                    handler.postDelayed(pendingPlaceSearch, 650);
                }
            }
            @Override public void afterTextChanged(android.text.Editable text) {}
        });
        text("Or tap a location on the map", 16);
        JSONObject initial = pickup ? pickupPoint : destinationPoint;
        double lat = initial == null ? 12.9716 : initial.optDouble("lat", 12.9716);
        double lon = initial == null ? 77.5946 : initial.optDouble("lon", 77.5946);
        StreetMapView map = new StreetMapView(this, lat, lon, (mapLat, mapLon) -> {
                cancelPlaceSearch();
                runNative(() -> api("/api/maps/reverse?lat=" + mapLat + "&lon=" + mapLon, null), result -> {
                    JSONObject place = (JSONObject) result;
                    new AlertDialog.Builder(this).setTitle(pickup ? "Use this pickup?" : "Use this destination?")
                            .setMessage(place.optString("label")).setNegativeButton("Cancel", null)
                            .setPositiveButton("Use location", (dialog, which) -> setPlace(pickup, place)).show();
                });
        });
        screen.addView(map, new LinearLayout.LayoutParams(-1, dp(288)));
        TextView attribution = text("© OpenStreetMap contributors", 12);
        attribution.setOnClickListener(v -> {
            try {
                startActivity(new android.content.Intent(android.content.Intent.ACTION_VIEW,
                        android.net.Uri.parse("https://www.openstreetmap.org/copyright")));
            } catch (android.content.ActivityNotFoundException missing) {
                status.setText("A browser is needed to open map credits.");
            }
        });
        compactActions("Zoom in", () -> map.zoomBy(1), "Zoom out", () -> map.zoomBy(-1));
        secondaryAction("Back to Home", v -> home());
    }

    private void cancelPlaceSearch() {
        placeRevision.incrementAndGet();
        if (pendingPlaceSearch != null) handler.removeCallbacks(pendingPlaceSearch);
        pendingPlaceSearch = null;
    }

    private void searchPlaces(EditText query, LinearLayout results, boolean pickup, boolean submitted) {
        cancelPlaceSearch();
        int revision = placeRevision.get();
        String term = query.getText().toString().trim();
        if (term.length() < 3 || term.length() > 150) {
            status.setText("Enter 3 to 150 characters.");
            return;
        }
        if (submitted) {
            android.view.inputmethod.InputMethodManager keyboard = getSystemService(android.view.inputmethod.InputMethodManager.class);
            if (keyboard != null) keyboard.hideSoftInputFromWindow(query.getWindowToken(), 0);
        }
        status.setText("Looking up locations…");
        placeRequests.execute(() -> {
            if (placeRevision.get() != revision) return;
            try {
                JSONArray places = (JSONArray) jsonRequest(BuildConfig.EMA_API_URL,
                        "/api/maps/search?q=" + android.net.Uri.encode(term), null, null, null);
                onUi(() -> {
                    if (placeRevision.get() != revision) return;
                    results.removeAllViews();
                    status.setText(places.length() == 0
                            ? "No places found. Try a landmark or pick a point on the map." : "");
                    for (int i = 0; i < places.length(); i++) {
                        JSONObject place = places.optJSONObject(i);
                        if (place == null) continue;
                        Button row = new Button(this);
                        row.setText(place.optString("label"));
                        row.setAllCaps(false);
                        row.setMinHeight(dp(48));
                        row.setGravity(Gravity.START | Gravity.CENTER_VERTICAL);
                        row.setOnClickListener(v -> setPlace(pickup, place));
                        results.addView(row, new LinearLayout.LayoutParams(-1, -2));
                    }
                });
            } catch (IOException | JSONException failure) {
                onUi(() -> {
                    if (placeRevision.get() == revision) status.setText("Location search is unavailable. Try again.");
                });
            }
        });
    }

    private void setPlace(boolean pickup, JSONObject point) {
        if (pickup) pickupPoint = point;
        else destinationPoint = point;
        home();
    }

    private void findMatches() {
        JSONObject pickup = pickupPoint;
        JSONObject destination = destinationPoint;
        if (pickup == null || destination == null) return;
        runNative(() -> {
            JSONObject route = (JSONObject) api("/api/maps/route?pickup_lat=" + pickup.getDouble("lat")
                    + "&pickup_lon=" + pickup.getDouble("lon") + "&destination_lat="
                    + destination.getDouble("lat") + "&destination_lon=" + destination.getDouble("lon"), null);
            JSONObject body = new JSONObject().put("pickup", pickup).put("destination", destination)
                    .put("departure_mode", "now").put("group_size", 1).put("match_mode", "both")
                    .put("route_distance_km", route.getDouble("distance_km"))
                    .put("route_duration_min", route.getDouble("duration_min"))
                    .put("route_coordinates", route.getJSONArray("coordinates"));
            JSONObject created = (JSONObject) api("/api/journeys", body);
            String id = created.getJSONObject("journey").getString("id");
            JSONObject result = (JSONObject) api("/api/discovery/" + id, null);
            return result.put("own_journey_id", id).put("route_preview", route);
        }, result -> {
            JSONObject data = (JSONObject) result;
            matchingJourney = data.optString("own_journey_id");
            matches = data.optJSONArray("passengers");
            matchRoute = data.optJSONObject("route_preview");
            sentRequests.clear();
            showMatches();
        });
    }

    private void showMatches() {
        page("Available journeys");
        if (matchRoute != null) card(() -> {
            headingLine("Your route");
            text(pickupPoint.optString("label") + " → " + destinationPoint.optString("label"), 15);
            text(matchRoute.optString("distance_km") + " km · " + matchRoute.optString("duration_min") + " min", 14)
                    .setTextColor(MUTED);
            try {
                RouteMapView preview = new RouteMapView(this);
                preview.update(new JSONObject().put("route_coordinates", matchRoute.getJSONArray("coordinates")), null, null);
                screen.addView(preview, new LinearLayout.LayoutParams(-1, dp(125)));
            } catch (JSONException invalidRoute) {
                android.util.Log.d("EmaGo", "Route preview unavailable");
            }
        });
        compactActions(minimumMatch == 0 ? "Any match" : minimumMatch + "% match or more",
                this::pickMatchThreshold, verifiedOnly ? "Verified only ✓" : "All travellers", () -> {
                    verifiedOnly = !verifiedOnly;
                    showMatches();
                });
        int shown = 0;
        if (matches != null) for (int i = 0; i < matches.length(); i++) {
            JSONObject match = matches.optJSONObject(i);
            if (match == null || match.optInt("matchPercentage") < minimumMatch
                    || (verifiedOnly && !match.optBoolean("verified"))) continue;
            shown++;
            card(() -> matchCard(match));
        }
        if (shown == 0) card(() -> {
            headingLine("No matching journeys");
            text(minimumMatch > 0 || verifiedOnly ? "Try widening your filters." : "Publish your route so others can find it.", 15)
                    .setTextColor(MUTED);
        });
        if (matchingJourney != null) {
            String path = "/api/search-sessions/" + matchingJourney;
            button("Publish journey", v -> searchAction(path, "publish", "Journey published."));
            button("Retry search", v -> searchAction(path, "retry", "Search extended."));
            button("Cancel published journey", v -> new AlertDialog.Builder(this)
                    .setMessage("Cancel this published journey?")
                    .setNegativeButton("Keep journey", null)
                    .setPositiveButton("Cancel journey", (dialog, which) -> searchAction(path, "cancel", "Journey cancelled."))
                    .show());
        }
        button("Back to Home", v -> home());
    }

    private void pickMatchThreshold() {
        int[] thresholds = {0, 70, 80, 90};
        new AlertDialog.Builder(this).setTitle("Minimum route match")
                .setItems(new String[]{"Any match", "70%", "80%", "90%"}, (dialog, index) -> {
                    minimumMatch = thresholds[index];
                    showMatches();
                }).show();
    }

    private void matchCard(JSONObject match) {
        headingLine(match.optString("name", "Traveller"));
        text(match.optInt("matchPercentage") + "% match"
                + (match.optBoolean("verified") ? " · Verified" : ""), 14).setTextColor(GREEN);
        text(match.optString("pickup") + " → " + match.optString("destination"), 15);
        String departure = localDate(match.optString("departure"));
        if (!departure.isEmpty()) text(departure, 14).setTextColor(MUTED);
        JSONObject fare = match.optJSONObject("expectedFare");
        if (fare != null) text("Estimated fare · ₹" + fare.optString("amount"), 14).setTextColor(MUTED);
        String candidate = match.optString("id");
        String group = match.isNull("groupId") ? "" : match.optString("groupId");
        String id = matchingJourney;
        boolean requested = sentRequests.contains(candidate);
        Button connect = button(requested ? "Request sent" : group.isEmpty() ? "Connect" : "Join request",
                v -> runNative(() -> group.isEmpty()
                        ? api("/api/connections", new JSONObject().put("own_journey_id", id).put("other_journey_id", candidate))
                        : api("/api/groups/" + group, new JSONObject().put("action", "join").put("journey", id)),
                        result -> {
                            sentRequests.add(candidate);
                            v.setEnabled(false);
                            ((Button) v).setText("Request sent");
                            status.setText("Request sent.");
                        }));
        connect.setEnabled(!requested);
    }

    private void searchAction(String path, String action, String message) {
        runNative(() -> api(path + "/" + action, new JSONObject()), result -> {
            if ("cancel".equals(action)) {
                matchingJourney = null;
                matches = null;
                home();
            }
            status.setText(message);
        });
    }

    private void myRides() {
        page("My Rides", "My Rides");
        secondaryAction("Group rides", v -> groups());
        runNative(() -> api("/api/connections", null), result -> {
            JSONArray list = currentConnections(((JSONObject) result).optJSONArray("connections"));
            if (list.length() == 0) status.setText("No active rides or pending requests.");
            else for (int i = 0; i < list.length(); i++) {
                JSONObject ride = list.optJSONObject(i);
                if (ride == null) continue;
                String state = ride.optString("status");
                card(() -> {
                headingLine(ride.optString("passengerName", "Traveller"));
                String from = ride.optString("pickup", "");
                String to = ride.optString("destination", "");
                if (!from.isEmpty() && !to.isEmpty()) text(from + " → " + to, 15);
                text("pending".equals(state)
                        ? ("incoming".equals(ride.optString("direction")) ? "Incoming request" : "Request sent")
                        : "Connected", 14).setTextColor(GREEN);
                if ("accepted".equals(state) && !ride.optBoolean("chatClosed")) {
                    button("Open conversation", v -> conversation(ride.optString("id"), false));
                    button("Open group ride", v -> runNative(() -> api("/api/groups", new JSONObject()
                            .put("action", "open").put("journey", ride.getString("journeyId"))
                            .put("connection", ride.getString("id"))),
                            response -> conversation(((JSONObject) response).optString("id"), true)));
                }
                if ("pending".equals(state) && "incoming".equals(ride.optString("direction"))) {
                    button("Accept", v -> respond(ride, "accepted"));
                    secondaryAction("Decline", v -> respond(ride, "declined"));
                }
                });
            }
        });
    }

    private JSONArray currentConnections(JSONArray rows) {
        JSONArray active = new JSONArray();
        if (rows == null) return active;
        for (int i = 0; i < rows.length(); i++) {
            JSONObject ride = rows.optJSONObject(i);
            if (ride == null) continue;
            String state = ride.optString("status");
            if ("pending".equals(state) || ("accepted".equals(state) && !ride.optBoolean("chatClosed"))) active.put(ride);
        }
        return active;
    }

    private void respond(JSONObject ride, String action) {
        runNative(() -> api("/api/connections/" + ride.getString("id") + "/respond",
                new JSONObject().put("action", action)), result -> {
            if ("accepted".equals(action)) conversation(ride.optString("id"), false);
            else myRides();
        });
    }

    private void groups() {
        page("Group rides", "My Rides");
        compactActions("Normal rides", this::myRides, "Refresh", this::groups);
        runNative(() -> api("/api/groups", null), result -> {
            JSONArray groups = (JSONArray) result;
            if (groups.length() == 0) status.setText("No group rides.");
            for (int i = 0; i < groups.length(); i++) {
                JSONObject group = groups.optJSONObject(i);
                if (group == null || group.optBoolean("closed")) continue;
                String id = group.optString("id");
                String membership = group.optString("membership");
                String path = "/api/groups/" + id;
                card(() -> {
                headingLine("invited".equals(membership) ? "Group invitation"
                        : "requested".equals(membership) ? "Join request sent" : "Group journey");
                text(group.optString("pickup", "") + " → " + group.optString("destination", ""), 16);
                if ("accepted".equals(membership)) secondaryAction("Open conversation", v -> conversation(id, true));
                if ("invited".equals(membership)) {
                    button("Accept invitation", v -> groupDecision(path, "accept_invite", null,
                            () -> conversation(id, true)));
                    button("Decline invitation", v -> groupDecision(path, "decline_invite", null, this::groups));
                }
                JSONArray approvals = group.optJSONArray("requests");
                if (!group.optBoolean("host") || approvals == null) return;
                for (int index = 0; index < approvals.length(); index++) {
                    JSONObject approval = approvals.optJSONObject(index);
                    if (approval == null) continue;
                    String subject = approval.optString("id");
                    text("Join request · " + approval.optInt("seats") + " seat(s)", 16);
                    compactActions("Approve", () -> groupDecision(path, "approve", subject, () -> conversation(id, true)),
                            "Decline", () -> groupDecision(path, "decline", subject, this::groups));
                }
                });
            }
        });
    }

    private void groupDecision(String path, String action, String subject, Runnable done) {
        runNative(() -> api(path, new JSONObject().put("action", action).putOpt("subject", subject)),
                result -> done.run());
    }

    private void conversation(String id, boolean group) {
        page(group ? "Group conversation" : "Conversation");
        String path = group ? "/api/groups/" + id : "/api/chat/" + id + "/messages";
        compactActions("Booking & fare", () -> trip(id, group), "Route map", () -> routeMap(id, group));
        compactActions("Safety", () -> safetyActions(id, group), "Back to rides", () -> {
            if (group) groups(); else myRides();
        });
        runNative(() -> api(group ? path + "/chat" : path, null), result -> {
            JSONObject data = (JSONObject) result;
            JSONArray messages = data.optJSONArray("messages");
            if (messages == null || messages.length() == 0) text("No messages yet.", 16);
            else for (int i = 0; i < messages.length(); i++) {
                JSONObject message = messages.optJSONObject(i);
                if (message == null) continue;
                String name = group ? message.optString("name", "Traveller")
                        : message.optBoolean("isMine") ? "You" : "Traveller";
                card(() -> {
                    boolean mine = group ? message.optBoolean("mine") : message.optBoolean("isMine");
                    final int[] colors = {0xff155b8c, 0xff783d83, 0xff8b4b21, 0xff07604b};
                    int index = Math.floorMod(message.optInt("colorIndex"), colors.length);
                    TextView sender = text(name, 14);
                    sender.setTextColor(mine ? GREEN : colors[index]);
                    sender.setTypeface(Typeface.DEFAULT, Typeface.BOLD);
                    text(message.optString("body"), 16);
                });
            }
            boolean writable = group ? data.optBoolean("writable") : !data.optBoolean("chatClosed");
            if (writable) {
                EditText entry = field("Message", InputType.TYPE_CLASS_TEXT);
                button("Send", v -> {
                    String value = entry.getText().toString().trim();
                    if (value.isEmpty() || value.length() > 2000) {
                        status.setText("Enter 1 to 2,000 characters.");
                        return;
                    }
                    runNative(() -> api(path, group ? new JSONObject().put("action", "message").put("message", value)
                            : new JSONObject().put("body", value)),
                            sent -> conversation(id, group));
                });
            }
            button("Refresh conversation", v -> conversation(id, group));
        });
    }

    private void trip(String id, boolean group) {
        page("Booking & fare");
        button("Back to conversation", v -> conversation(id, group));
        String path = group ? "/api/groups/" + id : "/api/fares/" + id;
        String actionPath = group ? path : path + "/action";
        runNative(() -> api(path, null), result -> {
            JSONObject data = (JSONObject) result;
            JSONObject agreed = data.optJSONObject(group ? "fare" : "agreement");
            JSONObject pending = data.optJSONObject("pendingActual");
            JSONObject actual = data.optJSONObject(group ? "actualFare" : "actual");
            boolean booked = data.optBoolean("booked");
            boolean writable = group ? data.optBoolean("writable") : !data.optBoolean("readOnly");
            boolean locked = group ? data.optBoolean("locked") : agreed != null && agreed.optBoolean("locked");
            fitFare("Proposed or agreed fare", agreed);
            fitFare("Awaiting booked fare confirmation", pending);
            fitFare("Final booked fare", actual);
            if (group && !data.isNull("myShare")) text("Your share · ₹" + data.optString("myShare"), 16);
            if (writable && actual == null) {
                if (!locked) {
                    if (agreed == null || (group ? data.optBoolean("canRevise") : data.optInt("modificationCount") < 1))
                        button("Propose fare", v -> fareEditor(id, group, "propose"));
                    if (agreed != null && !(group ? data.optBoolean("agreed") : agreed.optBoolean("myAccepted"))) {
                        button("Accept proposed fare", v -> runNative(() -> {
                            JSONObject body = new JSONObject().put("action", group ? "agree" : "accept");
                            if (group) body.put("version", data.getInt("version"));
                            else body.put("revision", agreed.getString("revision"));
                            return api(actionPath, body);
                        }, saved -> trip(id, group)));
                    }
                } else if (!booked) {
                    button("Confirm cab booked", v -> groupDecision(actionPath, "book", null, () -> trip(id, group)));
                } else if (pending == null) {
                    button("Record booked fare", v -> fareEditor(id, group, "actual"));
                } else if (!(group ? data.optBoolean("bookedFareConfirmed") : pending.optBoolean("myAccepted"))) {
                    button("Confirm booked fare", v -> runNative(() -> {
                        JSONObject body = new JSONObject().put("action", "confirm_actual");
                        if (!group) body.put("revision", pending.getString("revision"));
                        return api(actionPath, body);
                    }, saved -> trip(id, group)));
                }
            }
            if (group && data.optBoolean("host") && data.optBoolean("open") && !locked)
                button("Invite someone", v -> groupCandidates(id));
            if (actual != null) {
                if (group) {
                    if (writable && !data.optBoolean("started"))
                        button("Start journey", v -> groupDecision(path, "start", null, () -> trip(id, true)));
                    if (writable && data.optBoolean("started") && !data.optBoolean("completed"))
                        button("Confirm completion", v -> groupDecision(path, "complete", null, () -> trip(id, true)));
                    if (data.optBoolean("completed")) text("Journey completed. Thank you!", 18);
                } else {
                    button("Trip progress", v -> normalProgress(id));
                }
            }
            button("Refresh fare", v -> trip(id, group));
        });
    }

    private void fitFare(String label, JSONObject fare) {
        if (fare == null) return;
        text(label, 16);
        text(fare.optString("provider") + " · " + fare.optString("category") + " · ₹" + fare.optString("amount"), 18);
    }

    private Spinner select(String[] options) {
        Spinner control = new Spinner(this);
        ArrayAdapter<String> adapter = new ArrayAdapter<>(this, android.R.layout.simple_spinner_item, options);
        adapter.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item);
        control.setAdapter(adapter);
        control.setMinimumHeight(dp(48));
        screen.addView(control);
        return control;
    }

    private void fareEditor(String id, boolean group, String action) {
        page("actual".equals(action) ? "Record booked fare" : "Propose fare");
        text("Cab service", 16);
        Spinner provider = select(new String[]{"Uber", "Rapido", "Ola", "Other"});
        text("Vehicle type", 16);
        Spinner category = select(new String[]{"Auto", "Mini", "Sedan", "SUV", "Other"});
        EditText amount = field("Total fare in rupees", InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        button("Submit fare", v -> {
            String value = amount.getText().toString().trim();
            if (!value.matches("[0-9]{1,6}(\\.[0-9]{1,2})?") ||
                    Double.parseDouble(value) <= 0 || Double.parseDouble(value) > 100000) {
                status.setText("Enter a fare between ₹0.01 and ₹100,000.");
                return;
            }
            String service = (String) provider.getSelectedItem();
            String vehicle = (String) category.getSelectedItem();
            runNative(() -> {
                JSONObject fare = new JSONObject().put("provider", service).put("category", vehicle).put("amount", value);
                JSONObject body = group ? new JSONObject().put("fare", fare) : fare;
                return api(group ? "/api/groups/" + id : "/api/fares/" + id + "/action", body.put("action", action));
            }, result -> trip(id, group));
        });
        button("Back to fare", v -> trip(id, group));
    }

    private void groupCandidates(String id) {
        page("Invite someone");
        button("Back to fare", v -> trip(id, true));
        String path = "/api/groups/" + id;
        runNative(() -> api(path + "/candidates", null), result -> {
            JSONArray travellers = (JSONArray) result;
            if (travellers.length() == 0) status.setText("No compatible journeys.");
            for (int i = 0; i < travellers.length(); i++) {
                JSONObject candidate = travellers.optJSONObject(i);
                if (candidate == null) continue;
                text(candidate.optString("name", "Traveller"), 17);
                button("Invite", v -> runNative(() -> api(path, new JSONObject().put("action", "invite")
                        .put("journey", candidate.getString("id"))), sent -> trip(id, true)));
            }
        });
    }

    private static final int TRACKING_PERMISSION = 13;
    private String trackingId;
    private Runnable trackingPoll;
    private boolean trackingVisible;
    private LocationListener trackingListener;
    private Location trackingFix;
    private boolean trackingRequested;
    private RouteMapView trackingMap;
    private TextView sharingStatus;

    private void routeMap(String id, boolean group) {
        page(group ? "Group route" : "Live route");
        RouteMapView map = new RouteMapView(this);
        screen.addView(map, new LinearLayout.LayoutParams(-1, dp(290)));
        text(group ? "Green: your pickup. Purple: other pickups."
                : "Green: your position. Purple: other traveller.", 15);
        button("Back to conversation", v -> conversation(id, group));
        if (group) {
            runNative(() -> api("/api/groups/" + id, null), result -> {
                JSONObject state = (JSONObject) result;
                map.update(state.optJSONObject("route"), null, state.optJSONArray("pickups"));
                if (state.optJSONObject("route") == null) status.setText("No route is available.");
            });
            return;
        }
        trackingId = id;
        trackingVisible = true;
        trackingMap = map;
        sharingStatus = text("Location sharing is off.", 15);
        button("Share my location", v -> startTracking());
        button("Stop sharing", v -> stopSharing(true));
        trackingPoll = () -> pollTracking(id);
        trackingPoll.run();
    }

    private void startTracking() {
        if (trackingId == null || trackingRequested) return;
        if (!hasLocation()) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                    Manifest.permission.ACCESS_COARSE_LOCATION}, TRACKING_PERMISSION);
            return;
        }
        String provider = null;
        if (checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
                && location.isProviderEnabled(LocationManager.GPS_PROVIDER)) provider = LocationManager.GPS_PROVIDER;
        else if (location.isProviderEnabled(LocationManager.NETWORK_PROVIDER)) provider = LocationManager.NETWORK_PROVIDER;
        if (provider == null) {
            sharingStatus.setText("Turn on phone location to share your position.");
            return;
        }
        trackingListener = new LocationListener() {
            @Override public void onLocationChanged(Location fix) { trackingFix = fix; }
            @Override public void onProviderEnabled(String name) {}
            @Override public void onProviderDisabled(String name) {}
            @Override public void onStatusChanged(String name, int state, Bundle info) {}
        };
        try {
            location.requestLocationUpdates(provider, 5000, 0, trackingListener, getMainLooper());
            trackingRequested = true;
            sharingStatus.setText("Waiting for a location fix…");
        } catch (IllegalArgumentException | SecurityException error) {
            trackingListener = null;
            sharingStatus.setText("Phone location is unavailable.");
        }
    }

    private void pollTracking(String id) {
        String session = token;
        Runnable currentPoll = trackingPoll;
        if (!trackingVisible || session == null || !id.equals(trackingId) || currentPoll == null) return;
        Location fix = trackingRequested ? trackingFix : null;
        requests.execute(() -> {
            String path = "/api/tracking/" + id;
            String shareResult = null;
            try {
                if (fix != null && android.os.SystemClock.elapsedRealtimeNanos() - fix.getElapsedRealtimeNanos() < 30_000_000_000L) {
                    try {
                        JSONObject payload = new JSONObject().put("latitude", fix.getLatitude())
                                .put("longitude", fix.getLongitude()).put("accuracy", fix.getAccuracy());
                        call(BuildConfig.EMA_API_URL, path, null, accessFor(session), payload);
                        shareResult = "Sharing location on this screen.";
                    } catch (IOException | JSONException failure) {
                        shareResult = "Could not update your shared location.";
                    }
                }
                JSONObject state = call(BuildConfig.EMA_API_URL, path, null, accessFor(session), null);
                String outcome = shareResult;
                onUi(() -> {
                    if (trackingPoll != currentPoll || !session.equals(token)) return;
                    trackingMap.update(state.optJSONObject("journey"), state.optJSONArray("locations"), null);
                    status.setText("");
                    if (state.optBoolean("closed")) stopSharing(false);
                    else if (trackingRequested && outcome != null) sharingStatus.setText(outcome);
                });
            } catch (IOException | JSONException error) {
                onUi(() -> {
                    if (trackingPoll == currentPoll && session.equals(token))
                        status.setText("Could not refresh the route.");
                });
            } finally {
                onUi(() -> {
                    if (trackingVisible && trackingPoll == currentPoll && session.equals(token)) {
                        handler.removeCallbacks(currentPoll);
                        handler.postDelayed(currentPoll, 7000);
                    }
                });
            }
        });
    }

    private void stopSharing(boolean clearRemote) {
        if (trackingListener != null) location.removeUpdates(trackingListener);
        trackingListener = null;
        trackingFix = null;
        boolean hadSharing = trackingRequested;
        trackingRequested = false;
        if (sharingStatus != null) sharingStatus.setText("Location sharing is off.");
        if (!clearRemote || !hadSharing || trackingId == null || token == null) return;
        String path = "/api/tracking/" + trackingId;
        JSONObject session = credentials;
        if (session == null) return;
        String bearer = session.optString("access_token");
        requests.execute(() -> {
            try {
                jsonRequest(BuildConfig.EMA_API_URL, path, null, bearer, null, "DELETE");
            } catch (IOException | JSONException failure) {
                android.util.Log.w("EmaGo", "Could not clear shared location");
            }
        });
    }

    private void leaveTracking() {
        stopSharing(true);
        if (trackingPoll != null) handler.removeCallbacks(trackingPoll);
        trackingPoll = null;
        trackingVisible = false;
        trackingId = null;
        trackingMap = null;
        sharingStatus = null;
    }

    private void normalProgress(String id) {
        page("Trip progress");
        button("Back to fare", v -> trip(id, false));
        runNative(() -> api("/api/completion/" + id, null), result -> {
            JSONObject progress = (JSONObject) result;
            if (progress.optBoolean("completed")) {
                text("Journey completed. Thank you!", 18);
                return;
            }
            if (progress.optBoolean("myConfirmed")) {
                text("You confirmed. Waiting for the other traveller.", 16);
                return;
            }
            button("Start journey", v -> runNative(() -> api("/api/tracking/" + id + "/start", new JSONObject()),
                    started -> status.setText("Journey started.")));
            if (progress.optBoolean("canConfirm")) {
                button("Confirm completion", v -> runNative(() -> api("/api/completion/" + id, new JSONObject()),
                        confirmed -> normalProgress(id)));
            }
        });
    }

    private void history(boolean saved) {
        page(saved ? "Saved Routes" : "Ride History", saved ? null : "History");
        if (saved) secondaryAction("Back to Home", v -> home());
        if (!saved) {
            secondaryAction("Saved Routes", v -> history(true));
            secondaryAction("Published routes", v -> publishedHistory());
        }
        runNative(() -> api(saved ? "/api/journey-history/saved" : "/api/connections", null), result -> {
            JSONArray list = ((JSONObject) result).optJSONArray(saved ? "routes" : "connections");
            if (list == null) list = new JSONArray();
            int shown = 0;
            for (int i = 0; i < list.length(); i++) {
                JSONObject ride = list.optJSONObject(i);
                if (ride == null || (!saved && !"completed".equals(ride.optString("status")))) continue;
                shown++;
                card(() -> {
                    String title = saved ? ride.optString("route_name", "Saved route")
                            : "Shared journey · " + ride.optString("passengerName", "Traveller");
                    headingLine(title);
                    if (!saved) {
                        String date = localDate(ride.optString("departureAt", ride.optString("createdAt")));
                        text(date.isEmpty() ? "Completed" : "Completed · " + date, 14);
                    }
                    text("Pickup · " + ride.optString(saved ? "pickup_label" : "pickup", "Unavailable"), 15);
                    text("Destination · " + ride.optString(saved ? "destination_label" : "destination", "Unavailable"), 15);
                    JSONObject fare = ride.optJSONObject("fare");
                    if (!saved && fare != null && !fare.isNull("share"))
                        text(String.format(java.util.Locale.ENGLISH, "Fare per seat · ₹%.2f", fare.optDouble("share")), 15);
                    if (saved) secondaryAction("Use route", v -> {
                        try {
                            JSONObject from = savedPoint(ride, "pickup");
                            JSONObject to = savedPoint(ride, "destination");
                            pickupPoint = from;
                            destinationPoint = to;
                            home();
                        } catch (JSONException error) {
                            status.setText("This saved route has no usable location.");
                        }
                    });
                    else {
                        if (!ride.isNull("journeyId")) secondaryAction("Save route", v -> saveRoute(ride.optString("journeyId")));
                        secondaryAction("View conversation", v -> conversation(ride.optString("id"), false));
                    }
                });
            }
            if (shown == 0) status.setText(saved ? "No saved routes." : "No completed shared journeys.");
        });
    }

    private void publishedHistory() {
        page("Published routes", "History");
        secondaryAction("Back to Ride History", v -> history(false));
        runNative(() -> api("/api/journey-history/", null), result -> {
            JSONArray journeys = ((JSONObject) result).optJSONArray("journeys");
            if (journeys == null || journeys.length() == 0) {
                status.setText("No published routes.");
                return;
            }
            for (int i = 0; i < journeys.length(); i++) {
                JSONObject journey = journeys.optJSONObject(i);
                if (journey == null) continue;
                card(() -> {
                    headingLine(journey.optString("pickup_label") + " → " + journey.optString("destination_label"));
                    String date = localDate(journey.optString("departure_at"));
                    if (!date.isEmpty()) text(date, 14);
                    secondaryAction("Save route", v -> saveRoute(journey.optString("id")));
                });
            }
        });
    }

    private void card(Runnable render) {
        LinearLayout outer = screen;
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setPadding(dp(14), dp(10), dp(14), dp(14));
        panel.setBackground(panelFill(Color.WHITE, true));
        panel.setElevation(dp(1));
        LinearLayout.LayoutParams layout = new LinearLayout.LayoutParams(-1, -2);
        layout.topMargin = dp(14);
        outer.addView(panel, layout);
        screen = panel;
        try { render.run(); } finally { screen = outer; }
    }

    private void headingLine(String title) {
        text(title, 19).setTypeface(Typeface.DEFAULT, Typeface.BOLD);
    }

    private String localDate(String timestamp) {
        try {
            java.time.Instant instant = java.time.OffsetDateTime.parse(timestamp).toInstant();
            return java.time.format.DateTimeFormatter.ofPattern("d MMM yyyy, h:mm a", java.util.Locale.ENGLISH)
                    .withZone(java.time.ZoneId.systemDefault()).format(instant);
        } catch (java.time.DateTimeException invalid) {
            return "";
        }
    }

    private JSONObject savedPoint(JSONObject route, String kind) throws JSONException {
        return new JSONObject().put("label", route.getString(kind + "_label"))
                .put("lat", route.getDouble(kind + "_lat")).put("lon", route.getDouble(kind + "_lon"));
    }

    private void saveRoute(String id) {
        page("Save route");
        EditText label = field("Route name", InputType.TYPE_CLASS_TEXT);
        button("Save", v -> {
            String value = label.getText().toString().trim();
            if (value.isEmpty() || value.length() > 80) {
                status.setText("Enter a route name up to 80 characters.");
                return;
            }
            runNative(() -> api("/api/journey-history/saved", new JSONObject()
                    .put("journey_id", id).put("route_name", value)), result -> history(true));
        });
        button("Back to History", v -> history(false));
    }

    private void account() {
        page("Profile & Safety", "You");
        Button signOut = secondaryAction("Sign out", v -> signOut());
        runNative(() -> {
            JSONObject data = (JSONObject) api("/api/account/status", null);
            JSONObject user = call(BuildConfig.SUPABASE_URL, "/auth/v1/user",
                    BuildConfig.SUPABASE_ANON_KEY, accessFor(nativeSession.get()), null);
            return data.put("profile", user);
        }, result -> {
            screen.removeView(signOut);
            JSONObject data = (JSONObject) result;
            JSONObject user = data.optJSONObject("profile");
            if (user != null) {
                JSONObject metadata = user.optJSONObject("user_metadata");
                String name = metadata == null ? "" : metadata.optString("full_name", metadata.optString("display_name"));
                card(() -> {
                    headingLine(name.isEmpty() ? "Your account" : name);
                    String email = user.optString("email");
                    if (!email.isEmpty()) text(email, 16);
                    String phone = user.optString("phone", "");
                    if (phone.isEmpty() && metadata != null) phone = metadata.optString("phone_number");
                    if (!phone.isEmpty()) text(phone, 16);
                    secondaryAction("Edit name", v -> editProfileName(name));
                });
            }
            card(() -> {
                headingLine("Account verification");
                text("Email · " + (data.optBoolean("email_verified") ? "Verified" : "Verification pending"), 16);
                text("Phone · " + (data.optBoolean("phone_verified") ? "Verified" : "Verification pending"), 16);
            });
            card(() -> {
                headingLine("Help & safety");
                text("To report a journey or block a traveller, open its conversation and tap Safety.", 15);
                secondaryAction("Help & Support", v -> support());
                secondaryAction("About EmaGo", v -> aboutApp(true));
                secondaryAction("Sign out", v -> signOut());
            });
        });
    }

    private void editProfileName(String name) {
        page("Edit profile name");
        EditText entry = field("Full name", InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_CAP_WORDS);
        entry.setText(name);
        button("Save name", v -> {
            String value = entry.getText().toString().trim();
            if (value.length() < 2 || value.length() > 80) {
                status.setText("Enter a name from 2 to 80 characters.");
                return;
            }
            runNative(() -> jsonRequest(BuildConfig.SUPABASE_URL, "/auth/v1/user",
                    BuildConfig.SUPABASE_ANON_KEY, accessFor(nativeSession.get()),
                    new JSONObject().put("data", new JSONObject().put("full_name", value)), "PUT"),
                    result -> account());
        });
        secondaryAction("Back to You", v -> account());
    }

    private void safetyActions(String id, boolean group) {
        page("Safety");
        text("Report a concern about this journey.", 16);
        Spinner reason = select(new String[]{"Harassment", "Fraud", "Unsafe behaviour",
                "Inappropriate messages", "Other"});
        EditText description = field("Details (optional)", InputType.TYPE_CLASS_TEXT);
        button("Submit report", v -> {
            String details = description.getText().toString().trim();
            String selected = (String) reason.getSelectedItem();
            if (details.length() > 2000) {
                status.setText("Keep the description under 2,000 characters.");
                return;
            }
            new AlertDialog.Builder(this).setMessage("Send this report to Ema Go support?")
                    .setNegativeButton("Cancel", null)
                    .setPositiveButton("Send report", (dialog, which) -> runNative(() -> {
                        JSONObject report = new JSONObject().put("reason", selected).put("description", details);
                        return api(group ? "/api/groups/" + id : "/api/safety/" + id + "/report",
                                group ? report.put("action", "report") : report);
                    }, result -> {
                        status.setText("Report submitted.");
                        v.setEnabled(false);
                    })).show();
        });
        if (!group) button("Block traveller", v -> new AlertDialog.Builder(this)
                .setMessage("Block this traveller from future connections?")
                .setNegativeButton("Cancel", null)
                .setPositiveButton("Block", (dialog, which) -> runNative(
                        () -> api("/api/safety/" + id + "/block", new JSONObject()), result -> myRides()))
                .show());
        button("Back to conversation", v -> conversation(id, group));
    }

    private void support() {
        page("Help & Support");
        EditText message = field("Describe your issue or suggestion", InputType.TYPE_CLASS_TEXT);
        button("Send feedback", v -> {
            String value = message.getText().toString().trim();
            if (value.length() < 5 || value.length() > 2000) {
                status.setText("Enter 5 to 2,000 characters.");
                return;
            }
            runNative(() -> api("/api/safety/feedback", new JSONObject().put("category", "Other").put("message", value)),
                    result -> {
                        message.setText("");
                        status.setText("Feedback sent.");
                    });
        });
        button("Back to Home", v -> home());
    }

    private Object api(String path, JSONObject body) throws IOException, JSONException {
        return jsonRequest(BuildConfig.EMA_API_URL, path, null, accessFor(nativeSession.get()), body);
    }

    private final ThreadLocal<String> nativeSession = new ThreadLocal<>();

    private void runNative(Callable<Object> work, java.util.function.Consumer<Object> render) {
        LinearLayout target = screen;
        String session = token;
        if (session == null || !status.isEnabled()) return;
        status.setEnabled(false);
        status.setText("Loading…");
        requests.execute(() -> {
            nativeSession.set(session);
            try {
                Object result = work.call();
                onUi(() -> {
                    if (target != screen || !session.equals(token)) return;
                    status.setEnabled(true);
                    status.setText("");
                    render.accept(result);
                });
            } catch (Exception error) {
                onUi(() -> {
                    if (target != screen || !session.equals(token)) return;
                    status.setEnabled(true);
                    if (error instanceof ApiFailure && ((ApiFailure) error).status == 401) {
                        forgetSession();
                        pickupPoint = destinationPoint = null;
                        matches = null;
                        matchingJourney = null;
                        signInScreen();
                        status.setText("Please sign in again.");
                    } else {
                        status.setText(error instanceof ApiFailure && error.getMessage() != null
                                ? error.getMessage() : "Could not complete this action. Try again.");
                    }
                });
            } finally {
                nativeSession.remove();
            }
        });
    }

    private void showNearby(JSONArray rides) {
        page("Nearby rides");
        button("Find rides near me", v -> locate());
        button("Back to Home", v -> { stopLocation(); home(); });
        if (rides == null) {
            text("Use your location to browse shared rides within 5 km.", 16);
        } else if (rides.length() == 0) {
            status.setText("No nearby rides right now.");
        } else {
            for (int i = 0; i < rides.length(); i++) {
                JSONObject ride = rides.optJSONObject(i);
                if (ride == null) continue;
                String name = ride.optString("name", "Traveller").trim().split("\\s+", 2)[0];
                String heading = name + " · " + ride.optString("destination", "Destination");
                text(heading, 17);
                text(ride.optString("pickupDistanceKm") + " km away · " + ride.optInt("groupSize") + " seat(s)", 14);
                button("View traveller", v -> {
                    AlertDialog dialog = new AlertDialog.Builder(this)
                        .setTitle(name)
                        .setMessage(ride.optBoolean("verified") ? "Verified" : "Verification pending")
                        .setPositiveButton("Close", null).create();
                    if (dialog.getWindow() != null) {
                        dialog.getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
                    }
                    dialog.show();
                });
            }
        }
    }

    private boolean hasLocation() {
        return checkSelfPermission(Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            || checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED;
    }

    private void locate() {
        if (!hasLocation()) {
            requestPermissions(new String[]{Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION}, PICKUP_PERMISSION);
            return;
        }
        stopLocation();
        String provider = location.isProviderEnabled(LocationManager.NETWORK_PROVIDER) ? LocationManager.NETWORK_PROVIDER
            : location.isProviderEnabled(LocationManager.GPS_PROVIDER) ? LocationManager.GPS_PROVIDER : null;
        if (provider == null) { status.setText("Turn on location and try again."); return; }
        status.setText("Finding your location…");
        listener = new LocationListener() {
            @Override public void onLocationChanged(Location pickup) {
                if (listener != this || token == null) return;
                stopLocation();
                fetchNearby(pickup);
            }
            @Override public void onProviderEnabled(String provider) {}
            @Override public void onProviderDisabled(String provider) {}
            @Override public void onStatusChanged(String provider, int state, Bundle extras) {}
        };
        try {
            location.requestLocationUpdates(provider, 1000, 0, listener, Looper.getMainLooper());
            handler.postDelayed(locationTimeout, 15000);
        } catch (SecurityException | IllegalArgumentException failure) {
            stopLocation();
            status.setText("Location is unavailable. Check your Android location settings.");
        }
    }

    private final Runnable locationTimeout = () -> {
        stopLocation();
        status.setText("Could not find your location. Try again.");
    };

    private void stopLocation() {
        handler.removeCallbacks(locationTimeout);
        if (listener != null) {
            location.removeUpdates(listener);
            listener = null;
        }
    }

    @Override public void onRequestPermissionsResult(int code, String[] permissions, int[] grants) {
        super.onRequestPermissionsResult(code, permissions, grants);
        if (code == TRACKING_PERMISSION && trackingId != null) {
            if (hasLocation()) startTracking();
            else sharingStatus.setText("Location permission was declined.");
        }
        if (code == PICKUP_PERMISSION && token != null) {
            if (hasLocation()) locate();
            else status.setText("Allow location to find nearby rides.");
        }
    }

    private void fetchNearby(Location pickup) {
        String session = token;
        LinearLayout target = screen;
        status.setText("Checking nearby rides…");
        requests.execute(() -> {
            try {
                String path = "/api/discovery/nearby?lat=" + pickup.getLatitude() + "&lon=" + pickup.getLongitude();
                JSONArray rides = call(BuildConfig.EMA_API_URL, path, null, accessFor(session), null).getJSONArray("passengers");
                onUi(() -> { if (target == screen && session.equals(token)) showNearby(rides); });
            } catch (Exception failure) {
                onUi(() -> {
                    if (target != screen || !session.equals(token)) return;
                    int code = failure instanceof ApiFailure ? ((ApiFailure) failure).status : 0;
                    if (code == 401) { forgetSession(); signInScreen(); status.setText("Please sign in again."); }
                    else status.setText(code == 403 ? "This account cannot access Nearby rides." : "Could not load nearby rides. Try again.");
                });
            }
        });
    }

    private static JSONObject call(String origin, String path, String key, String token, JSONObject body)
            throws IOException, JSONException {
        return (JSONObject) jsonRequest(origin, path, key, token, body);
    }

    private static Object jsonRequest(String origin, String path, String key, String token, JSONObject body)
            throws IOException, JSONException {
        return jsonRequest(origin, path, key, token, body, body == null ? "GET" : "POST");
    }

    private static Object jsonRequest(String origin, String path, String key, String token, JSONObject body, String method)
            throws IOException, JSONException {
        URL url = new URL(origin.replaceAll("/+$", "") + path);
        if (!"https".equals(url.getProtocol())) throw new IOException("HTTPS is required.");
        HttpURLConnection connection = (HttpURLConnection) url.openConnection();
        try {
            connection.setInstanceFollowRedirects(false);
            connection.setConnectTimeout(15000);
            connection.setReadTimeout(30000);
            connection.setRequestProperty("Accept", "application/json");
            if (key != null) connection.setRequestProperty("apikey", key);
            if (token != null) connection.setRequestProperty("Authorization", "Bearer " + token);
            connection.setRequestMethod(method);
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json");
                try (OutputStream output = connection.getOutputStream()) {
                    output.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int code = connection.getResponseCode();
            if (code < 200 || code >= 300) {
                String detail = null;
                InputStream error = connection.getErrorStream();
                if (error != null) {
                    try (BufferedReader reader = new BufferedReader(new InputStreamReader(error, StandardCharsets.UTF_8))) {
                        String line = reader.readLine();
                        if (line != null) {
                            JSONObject data = new JSONObject(line);
                            Object value = data.opt("detail");
                            if (value instanceof String) detail = (String) value;
                            else detail = data.optString("msg", data.optString("message", null));
                        }
                    } catch (JSONException ignored) {
                    }
                }
                throw new ApiFailure(code, detail);
            }
            try (BufferedReader input = new BufferedReader(new InputStreamReader(connection.getInputStream(), StandardCharsets.UTF_8))) {
                StringBuilder result = new StringBuilder();
                String line;
                while ((line = input.readLine()) != null) result.append(line);
                return new JSONTokener(result.toString()).nextValue();
            }
        } finally {
            connection.disconnect();
        }
    }

    private static final class ApiFailure extends IOException {
        final int status;
        ApiFailure(int status, String detail) { super(detail); this.status = status; }
    }

    private void onUi(Runnable action) {
        runOnUiThread(() -> { if (!isFinishing() && !isDestroyed()) action.run(); });
    }

    @Override protected void onStop() {
        trackingVisible = false;
        stopLocation();
        stopSharing(true);
        if (trackingPoll != null) handler.removeCallbacks(trackingPoll);
        super.onStop();
    }

    @Override protected void onRestart() {
        super.onRestart();
        if (trackingPoll != null) {
            trackingVisible = true;
            handler.removeCallbacks(trackingPoll);
            handler.post(trackingPoll);
        }
    }
    @Override protected void onDestroy() { cancelPlaceSearch(); placeRequests.shutdownNow(); requests.shutdown(); super.onDestroy(); }
}
