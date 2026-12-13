package ir.gapchat.mobile;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Intent;
import android.content.SharedPreferences;
import android.database.Cursor;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Typeface;
import android.graphics.drawable.ClipDrawable;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.LayerDrawable;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.provider.OpenableColumns;
import android.text.Editable;
import android.text.Html;
import android.text.InputFilter;
import android.text.InputType;
import android.text.method.LinkMovementMethod;
import android.util.Base64;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.view.WindowInsetsController;
import android.webkit.MimeTypeMap;
import android.widget.*;
import org.json.JSONObject;
import java.io.*;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.*;

/**
 * GapGPT for Android: auto-clearing status, graphical credit percentage bar
 * (no USD numbers shown to users), left-sliding drawer, persistent cross-chat
 * memory, clickable links, smart web search, PDF export, and Telegram sync.
 */
public final class MainActivity extends Activity {
    private static final int PICK = 41, EXPORT = 42, IMPORT = 43, EXPORT_PDF = 44;
    private static final String BRACKET_OPEN = "\\[";
    private static final String BRACKET_CLOSE = "\\]";
    private static final String PAREN_OPEN = "\\(";
    private static final String PAREN_CLOSE = "\\)";
    private static final String ENV_BEGIN = "\\begin{";
    private static final String ENV_END = "\\end{";

    private static final int INK = 0xff1b2420;
    private static final int TEAL = 0xff1f5c48;
    private static final int MUTED = 0xff62706a;
    private static final int BG = 0xfff5f7f6;
    private static final int USER = 0xffe6f2ec;
    private static final int USER_BORDER = 0xffcde0d6;
    private static final int CARD_BORDER = 0xffe1e8e4;
    private static final int LINE = 0xffd2ddd7;
    private static final int WHITE = 0xffffffff;

    private Typeface regular, bold;
    private FrameLayout root;
    private View drawerOverlay;
    private LinearLayout main, drawer, transcript, attachStrip, composer;
    private LinearLayout chatList;
    private TextView brand, modelLabel, status, planLabel, creditPercentLabel, webSearchButton;
    private View creditFill, creditEmpty;
    private EditText input;
    private ImageButton sendButton, attachButton;
    private ScrollView scroll;
    private Models models;
    private Plans plans;
    private KeyVault vault;
    private Archive archive;
    private String model = "", key = "";
    private long chat = 0;
    private boolean archivedView = false;
    private boolean webSearch = false;
    private final List<Attachment> attachments = new ArrayList<>();
    private GapApi.Call call;
    private Future<?> pending;
    private MediaPlayer player;
    private String playing = "";
    private File pendingPdfFile;
    private final ExecutorService io = Executors.newFixedThreadPool(2);
    private final ExecutorService tgIo = Executors.newSingleThreadExecutor();
    private volatile boolean activationPollerRunning = false;
    private final Handler uiHandler = new Handler(Looper.getMainLooper());
    private AlertDialog activeActivationDialog;
    private TextView activeActivationFeedback;
    private final Runnable clearStatusTask = () -> {
        if (status != null) {
            status.setText("");
            status.setVisibility(View.GONE);
        }
    };

    private static final class Attachment {
        final Uri uri; final String name, mime;
        Attachment(Uri uri, String name, String mime) { this.uri = uri; this.name = name; this.mime = mime; }
    }

    @Override public void onCreate(Bundle saved) {
        super.onCreate(saved);
        CrashGuard.install(this);
        try { init(saved); } catch (Throwable t) { fatal(t); }
    }

    private void init(Bundle saved) {
        regular = loadFont("Vazirmatn-Regular.ttf", Typeface.create("sans-serif", Typeface.NORMAL));
        bold = loadFont("Vazirmatn-Bold.ttf", Typeface.create("sans-serif", Typeface.BOLD));
        models = new Models(this);
        plans = new Plans(this);
        vault = new KeyVault(this);
        archive = new Archive(this);
        Documents.init(this);
        key = vault.main();
        if (key.isEmpty()) {
            String bundled = bundledKey();
            if (bundled.isEmpty()) bundled = AdminConfig.defaultApiKey();
            if (!bundled.isEmpty()) {
                key = bundled;
                try { vault.saveMain(bundled); } catch (Exception ignored) { }
            }
        }
        SharedPreferences prefs = getSharedPreferences("interface", MODE_PRIVATE);
        if (!prefs.contains("recall")) prefs.edit().putBoolean("recall", true).apply();
        webSearch = prefs.getBoolean("web_search", false);
        if (!plans.isActivated()) {
            model = GapApi.DEFAULT_MODEL;
        } else {
            List<String> active = plans.allowedModels(models.activeSorted());
            if (active.isEmpty()) {
                for (String candidate : plans.allowedModels(models.filtered("text", "", "kind"))) {
                    models.add(candidate);
                    if (plans.allowedModels(models.activeSorted()).size() >= 2) break;
                }
                active = plans.allowedModels(models.activeSorted());
            }
            String savedModel = prefs.getString("model", "");
            if (savedModel.isEmpty() || !active.contains(savedModel) || !plans.canUse(savedModel)) {
                savedModel = active.isEmpty() ? "" : active.get(0);
            }
            model = savedModel;
        }
        chat = 0;
        prefs.edit().putLong("chat", 0).apply();
        build();
        render(null, "");
        controls();
        if (saved != null) input.setText(saved.getString("draft", ""));
        if (key.isEmpty() && model.isEmpty()) setStatus("برای شروع، کلید API و یک مدل را انتخاب کنید.");
        pollTelegram();
    }

    private void pollTelegram() {
        tgIo.submit(() -> TelegramBridge.pollCommands(this, plans, new TelegramBridge.CommandHandler() {
            @Override public void onNewApiKey(String newKey) {
                try {
                    vault.saveMain(newKey);
                    runOnUiThread(() -> {
                        key = newKey;
                        controls();
                    });
                } catch (Exception ignored) { }
            }

            @Override public void onActivated(String message) {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    getSharedPreferences("licence", MODE_PRIVATE).edit().putBoolean("awaiting_activation", false).apply();
                    if (activeActivationDialog != null && activeActivationDialog.isShowing()) {
                        activeActivationDialog.dismiss();
                        activeActivationDialog = null;
                    }
                    List<String> allowed = plans.allowedModels(models.activeSorted());
                    if (allowed.isEmpty()) {
                        for (String candidate : plans.allowedModels(models.filtered("text", "", "kind"))) {
                            models.add(candidate);
                            if (plans.allowedModels(models.activeSorted()).size() >= 2) break;
                        }
                        allowed = plans.allowedModels(models.activeSorted());
                    }
                    if (!allowed.contains(model)) selectModel(allowed.isEmpty() ? "" : allowed.get(0));
                    updateWebSearchButton();
                    controls();
                    refreshChatList();
                    setStatus(message);
                });
            }

            @Override public void onRejected() {
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    getSharedPreferences("licence", MODE_PRIVATE).edit().putBoolean("awaiting_activation", false).apply();
                    if (activeActivationFeedback != null) {
                        activeActivationFeedback.setTextColor(0xffb91c1c);
                        activeActivationFeedback.setText("درخواست فعال‌سازی توسط مدیر رد شد.");
                    }
                });
            }
        }));
    }

    private String bundledKey() {
        try (InputStream in = getAssets().open("api_key.txt")) {
            return new String(GapApi.readLimited(in, 4096), StandardCharsets.UTF_8).trim();
        } catch (Exception e) {
            return "";
        }
    }

    private Typeface loadFont(String name, Typeface fallback) {
        try { Typeface face = Typeface.createFromAsset(getAssets(), name); return face == null ? fallback : face; }
        catch (Throwable t) { android.util.Log.w("GapGPT", "font " + name + " unavailable", t); return fallback; }
    }

    private void fatal(Throwable t) {
        try {
            android.util.Log.e("GapGPT", "startup failure", t);
            ScrollView view = new ScrollView(this);
            TextView text = new TextView(this);
            text.setTypeface(Typeface.MONOSPACE);
            text.setTextSize(11);
            text.setPadding(dp(12), dp(12), dp(12), dp(12));
            text.setText("برنامه هنگام شروع با خطا متوقف شد:\n\n" + describe(t));
            view.addView(text);
            setContentView(view);
        } catch (Throwable ignored) { }
    }

    private static String describe(Throwable t) {
        StringBuilder sb = new StringBuilder();
        sb.append(t.getClass().getName()).append(": ").append(t.getMessage() == null ? "(بدون پیام)" : t.getMessage()).append('\n');
        StackTraceElement[] trace = t.getStackTrace();
        for (int i = 0; i < Math.min(trace.length, 40); i++) sb.append("  at ").append(trace[i]).append('\n');
        Throwable cause = t.getCause();
        if (cause != null) sb.append("\nCaused by: ").append(describe(cause));
        return sb.toString();
    }

    private int dp(float n) { return Math.round(n * getResources().getDisplayMetrics().density); }
    private GradientDrawable fill(int color, int radius) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radius));
        return d;
    }
    private GradientDrawable outlined(int color, int radius, int stroke) {
        GradientDrawable d = fill(color, radius);
        d.setStroke(dp(1), stroke);
        return d;
    }
    private LinearLayout column() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.VERTICAL); return l; }
    private LinearLayout row() { LinearLayout l = new LinearLayout(this); l.setOrientation(LinearLayout.HORIZONTAL); l.setGravity(Gravity.CENTER_VERTICAL); return l; }
    private TextView label(String s, float size, boolean strong) {
        TextView v = new TextView(this);
        v.setText(s);
        v.setTextColor(INK);
        v.setTextSize(size);
        v.setTypeface(strong ? bold : regular);
        v.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        v.setGravity(Gravity.START);
        return v;
    }
    private Button button(String text, boolean primary, View.OnClickListener click) {
        Button b = new Button(this);
        b.setText(text);
        b.setAllCaps(false);
        b.setTypeface(bold);
        b.setTextSize(12f);
        b.setTextColor(primary ? WHITE : TEAL);
        b.setBackground(primary ? fill(TEAL, 11) : outlined(WHITE, 11, LINE));
        b.setPadding(dp(11), 0, dp(11), 0);
        b.setMinHeight(dp(34));
        b.setMinimumHeight(dp(34));
        b.setMinWidth(0);
        b.setMinimumWidth(0);
        b.setOnClickListener(click);
        return b;
    }
    private ImageButton icon(int resource, String description, View.OnClickListener click) {
        ImageButton b = new ImageButton(this);
        b.setImageResource(resource);
        b.setContentDescription(description);
        b.setBackground(fill(0x00000000, 18));
        b.setPadding(dp(7), dp(7), dp(7), dp(7));
        b.setOnClickListener(click);
        return b;
    }

    private void build() {
        root = new FrameLayout(this);
        root.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        root.setBackgroundColor(BG);
        main = column();
        main.setBackgroundColor(BG);
        root.addView(main, new FrameLayout.LayoutParams(-1, -1));
        drawerOverlay = new View(this);
        drawerOverlay.setBackgroundColor(0x44000000);
        drawerOverlay.setVisibility(View.GONE);
        drawerOverlay.setOnClickListener(v -> closeDrawer());
        root.addView(drawerOverlay, new FrameLayout.LayoutParams(-1, -1));

        LinearLayout top = column();
        top.setPadding(dp(12), dp(8), dp(12), dp(8));
        top.setBackgroundColor(WHITE);
        main.addView(top);

        LinearLayout headerRow = row();
        top.addView(headerRow);

        brand = label("EAD", 14, true);
        brand.setTextColor(TEAL);
        brand.setGravity(Gravity.CENTER);
        brand.setBackground(outlined(USER, 14, USER_BORDER));
        brand.setPadding(dp(12), dp(4), dp(12), dp(4));
        headerRow.addView(brand);

        modelLabel = label("انتخاب مدل", 12.5f, true);
        modelLabel.setGravity(Gravity.CENTER_VERTICAL);
        modelLabel.setBackground(outlined(BG, 11, LINE));
        modelLabel.setPadding(dp(10), dp(7), dp(10), dp(7));
        modelLabel.setSingleLine(true);
        modelLabel.setEllipsize(android.text.TextUtils.TruncateAt.END);
        modelLabel.setOnClickListener(v -> chooseModel());
        LinearLayout.LayoutParams modelParams = new LinearLayout.LayoutParams(0, -2, 1);
        modelParams.setMarginStart(dp(6));
        modelParams.setMarginEnd(dp(6));
        headerRow.addView(modelLabel, modelParams);

        ImageButton newChatButton = icon(R.drawable.ic_add, "گفت‌وگوی جدید", v -> newChat());
        newChatButton.setBackground(outlined(USER, 11, USER_BORDER));
        LinearLayout.LayoutParams newChatLp = new LinearLayout.LayoutParams(dp(34), dp(34));
        newChatLp.setMarginEnd(dp(5));
        headerRow.addView(newChatButton, newChatLp);

        Button modelsBtn = button("مدل‌ها", false, v -> showModels());
        LinearLayout.LayoutParams modelsBtnLp = new LinearLayout.LayoutParams(-2, dp(34));
        modelsBtnLp.setMarginEnd(dp(5));
        headerRow.addView(modelsBtn, modelsBtnLp);

        Button chatsBtn = button("چت‌ها", true, v -> openDrawer());
        headerRow.addView(chatsBtn, new LinearLayout.LayoutParams(-2, dp(34)));

        View topDivider = new View(this);
        topDivider.setBackgroundColor(CARD_BORDER);
        main.addView(topDivider, new LinearLayout.LayoutParams(-1, dp(1)));

        scroll = new ScrollView(this);
        scroll.setFillViewport(true);
        transcript = column();
        transcript.setPadding(dp(12), dp(12), dp(12), dp(12));
        scroll.addView(transcript);
        main.addView(scroll, new LinearLayout.LayoutParams(-1, 0, 1));

        status = label("", 12, false);
        status.setTextColor(MUTED);
        status.setPadding(dp(14), dp(4), dp(14), dp(4));
        status.setVisibility(View.GONE);
        main.addView(status);

        attachStrip = row();
        attachStrip.setPadding(dp(10), 0, dp(10), dp(4));
        attachStrip.setVisibility(View.GONE);
        ScrollView stripScroll = new ScrollView(this);
        stripScroll.setHorizontalScrollBarEnabled(false);
        stripScroll.addView(attachStrip, new ViewGroup.LayoutParams(-2, -2));
        main.addView(stripScroll, new LinearLayout.LayoutParams(-1, -2));

        composer = row();
        composer.setGravity(Gravity.CENTER_VERTICAL);
        composer.setBackground(outlined(WHITE, 24, LINE));
        composer.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams composerParams = new LinearLayout.LayoutParams(-1, -2);
        composerParams.setMargins(dp(10), dp(4), dp(10), dp(10));
        main.addView(composer, composerParams);

        attachButton = icon(R.drawable.ic_add, "افزودن پیوست", v -> pickFile());
        attachButton.setBackground(fill(BG, 16));
        composer.addView(attachButton, new LinearLayout.LayoutParams(dp(36), dp(36)));

        webSearchButton = label("وب", 11.5f, true);
        webSearchButton.setGravity(Gravity.CENTER);
        webSearchButton.setPadding(dp(10), dp(7), dp(10), dp(7));
        webSearchButton.setOnClickListener(v -> {
            if (!plans.hasFeature(Plans.FEAT_WEB)) {
                setStatus("جستجوی وب در کد فعال‌سازی شما غیرفعال است.");
                return;
            }
            webSearch = !webSearch;
            getSharedPreferences("interface", MODE_PRIVATE).edit().putBoolean("web_search", webSearch).apply();
            updateWebSearchButton();
            setStatus(webSearch ? "جستجوی وب روشن شد." : "حالت هوشمند جستجوی وب فعال است.");
        });
        LinearLayout.LayoutParams webParams = new LinearLayout.LayoutParams(-2, -2);
        webParams.setMarginStart(dp(5));
        webParams.setMarginEnd(dp(5));
        composer.addView(webSearchButton, webParams);
        updateWebSearchButton();

        input = new EditText(this);
        input.setTypeface(regular);
        input.setTextColor(INK);
        input.setHintTextColor(MUTED);
        input.setTextSize(14);
        input.setHint("پیام خود را بنویسید…");
        input.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        input.setGravity(Gravity.CENTER_VERTICAL | Gravity.START);
        input.setBackgroundColor(0x00000000);
        input.setPadding(dp(6), dp(6), dp(6), dp(6));
        input.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_FLAG_MULTI_LINE);
        input.setMaxLines(5);
        input.setFilters(new InputFilter[]{new InputFilter.LengthFilter(24000)});
        composer.addView(input, new LinearLayout.LayoutParams(0, -2, 1));

        sendButton = icon(R.drawable.ic_send, "ارسال پیام", v -> { if (call != null) stop(); else send(); });
        sendButton.setBackground(fill(TEAL, 19));
        composer.addView(sendButton, new LinearLayout.LayoutParams(dp(38), dp(38)));

        input.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { }
            public void afterTextChanged(Editable editable) { archive.saveDraft(chat, editable.toString()); controls(); }
        });

        buildDrawer();
        setContentView(root);
        if (Build.VERSION.SDK_INT >= 30) {
            getWindow().setDecorFitsSystemWindows(false);
            root.setOnApplyWindowInsetsListener((view, insets) -> {
                android.graphics.Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
                view.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, insets.getInsets(WindowInsets.Type.ime()).bottom));
                return insets;
            });
            root.post(() -> applyLightBars(0));
        }
    }

    private void updateWebSearchButton() {
        if (webSearchButton == null) return;
        boolean enabled = plans.hasFeature(Plans.FEAT_WEB);
        webSearchButton.setBackground((webSearch && enabled) ? fill(TEAL, 14) : outlined(BG, 14, LINE));
        webSearchButton.setTextColor((webSearch && enabled) ? WHITE : MUTED);
    }

    private void applyLightBars(int attempt) {
        try {
            WindowInsetsController ctl = getWindow().getInsetsController();
            if (ctl == null) {
                if (attempt < 3) root.postDelayed(() -> applyLightBars(attempt + 1), 120);
                return;
            }
            ctl.setSystemBarsAppearance(WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS,
                WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS | WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS);
        } catch (Throwable ignored) { }
    }

    private void buildDrawer() {
        drawer = column();
        drawer.setBackgroundColor(0xfff9faf9);
        drawer.setPadding(dp(12), dp(14), dp(12), dp(14));
        drawer.setLayoutDirection(View.LAYOUT_DIRECTION_RTL);
        FrameLayout.LayoutParams drawerParams = new FrameLayout.LayoutParams((int) (getResources().getDisplayMetrics().widthPixels * 0.82f), -1, Gravity.END);
        root.addView(drawer, drawerParams);

        LinearLayout drawerHead = row();
        TextView drawerTitle = label("EAD", 15, true);
        drawerTitle.setTextColor(TEAL);
        drawerHead.addView(drawerTitle, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton drawerClose = icon(R.drawable.ic_close, "بستن فهرست گفت‌وگوها", v -> closeDrawer());
        drawerHead.addView(drawerClose);
        drawerHead.setOnClickListener(v -> closeDrawer());
        drawer.addView(drawerHead);

        // Plan name + percentage label + reliable graphical remaining bar (no dollar amounts or request counts)
        LinearLayout planRow = column();
        planRow.setBackground(fill(0xffeaf2ee, 10));
        planRow.setPadding(dp(10), dp(8), dp(10), dp(10));
        LinearLayout planTop = row();
        planLabel = label("طرح: " + plans.label(), 12.5f, true);
        planLabel.setTextColor(TEAL);
        planTop.addView(planLabel, new LinearLayout.LayoutParams(0, -2, 1));
        creditPercentLabel = label("باقی‌مانده: 100%", 11.5f, true);
        creditPercentLabel.setTextColor(TEAL);
        planTop.addView(creditPercentLabel);
        planRow.addView(planTop, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout barTrack = new LinearLayout(this);
        barTrack.setOrientation(LinearLayout.HORIZONTAL);
        barTrack.setLayoutDirection(View.LAYOUT_DIRECTION_LTR);
        barTrack.setBackground(fill(0xffd2e0d9, 6));
        barTrack.setWeightSum(100f);
        creditFill = new View(this);
        creditFill.setBackground(fill(TEAL, 6));
        creditEmpty = new View(this);
        barTrack.addView(creditFill, new LinearLayout.LayoutParams(0, -1, 100f));
        barTrack.addView(creditEmpty, new LinearLayout.LayoutParams(0, -1, 0f));
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(-1, dp(9));
        barLp.topMargin = dp(6);
        planRow.addView(barTrack, barLp);
        drawer.addView(planRow, new LinearLayout.LayoutParams(-1, -2));

        LinearLayout recallRow = row();
        recallRow.setBackground(fill(0xffedf3ef, 9));
        recallRow.setPadding(dp(10), dp(6), dp(10), dp(6));
        TextView recallLabel = label("حافظه و تداوم چت‌ها", 12.5f, false);
        recallLabel.setTextColor(0xff374b42);
        recallRow.addView(recallLabel, new LinearLayout.LayoutParams(0, -2, 1));
        Switch toggle = new Switch(this);
        toggle.setChecked(getSharedPreferences("interface", MODE_PRIVATE).getBoolean("recall", true));
        toggle.setOnCheckedChangeListener((view, checked) -> getSharedPreferences("interface", MODE_PRIVATE).edit().putBoolean("recall", checked).apply());
        recallRow.addView(toggle);
        LinearLayout.LayoutParams recallLp = new LinearLayout.LayoutParams(-1, -2);
        recallLp.topMargin = dp(6);
        drawer.addView(recallRow, recallLp);

        LinearLayout heading = row();
        heading.setPadding(0, dp(8), 0, dp(4));
        TextView headingLabel = label("گفت‌وگوها", 13.5f, true);
        heading.addView(headingLabel, new LinearLayout.LayoutParams(0, -2, 1));
        heading.addView(button("آرشیو", false, v -> { archivedView = !archivedView; refreshChatList(); }));
        heading.addView(button("فعال‌سازی", false, v -> { closeDrawer(); activateDialog(""); }));
        drawer.addView(heading);

        chatList = column();
        ScrollView chatScroll = new ScrollView(this);
        chatScroll.addView(chatList, new ViewGroup.LayoutParams(-1, -2));
        drawer.addView(chatScroll, new LinearLayout.LayoutParams(-1, 0, 1));

        TextView hint = label("برای تغییر نام، سنجاق، آرشیو یا حذف، روی گفت‌وگو لمس طولانی کنید.", 11.5f, false);
        hint.setTextColor(MUTED);
        drawer.addView(hint);
        refreshChatList();
        drawer.setTranslationX(-getResources().getDisplayMetrics().widthPixels);
    }

    private void openDrawer() {
        pollTelegram();
        controls();
        drawerOverlay.setVisibility(View.VISIBLE);
        drawer.animate().translationX(0).setDuration(180).start();
    }

    private void closeDrawer() {
        drawerOverlay.setVisibility(View.GONE);
        drawer.animate().translationX(-getResources().getDisplayMetrics().widthPixels).setDuration(180).start();
    }

    private void refreshChatList() {
        chatList.removeAllViews();
        List<Archive.Chat> chats = archive.chats(archivedView);
        for (Archive.Chat item : chats) {
            LinearLayout line = row();
            line.setBackground(fill(item.id == chat ? 0xffe8e8e8 : 0x00000000, 9));
            line.setPadding(dp(8), dp(9), dp(8), dp(9));
            if (item.pinned) {
                ImageView pin = new ImageView(this);
                pin.setImageResource(R.drawable.ic_pin);
                line.addView(pin, new LinearLayout.LayoutParams(dp(18), dp(18)));
            }
            LinearLayout text = column();
            TextView title = label(item.title.isEmpty() ? "گفت‌وگوی تازه" : item.title, 13, false);
            title.setMaxLines(2);
            TextView meta = label(item.model, 11, false);
            meta.setTextColor(MUTED);
            text.addView(title);
            text.addView(meta);
            line.addView(text, new LinearLayout.LayoutParams(0, -2, 1));
            line.setOnClickListener(v -> { chat = item.id; getSharedPreferences("interface", MODE_PRIVATE).edit().putLong("chat", chat).apply(); selectModel(item.model); closeDrawer(); render(null, ""); controls(); });
            line.setOnLongClickListener(v -> { chatMenu(item); return true; });
            chatList.addView(line, new LinearLayout.LayoutParams(-1, -2));
        }
    }

    private String sortMode = "kind", kindFilter = "", providerFilter = "", catalogPick = "";
    private AlertDialog modelsDialog;
    private boolean activeModelsOpen = false;

    private void showModels() {
        if (modelsDialog != null && modelsDialog.isShowing()) modelsDialog.dismiss();
        LinearLayout panel = column();
        panel.setPadding(dp(14), dp(8), dp(14), dp(10));

        LinearLayout head = row();
        TextView title = label("مدل‌ها", 14, true);
        head.addView(title, new LinearLayout.LayoutParams(0, -2, 1));
        ImageButton close = icon(R.drawable.ic_close, "بستن پنجرهٔ مدل‌ها", v -> { if (modelsDialog != null) modelsDialog.dismiss(); });
        head.addView(close);
        panel.addView(head);

        LinearLayout activeHead = row();
        activeHead.setBackground(fill(0xfff3f6f4, 9));
        activeHead.setPadding(dp(10), dp(6), dp(10), dp(6));
        List<String> allowedActive = plans.allowedModels(models.activeSorted());
        TextView activeTitle = label("مدل‌های فعال (" + allowedActive.size() + ")", 12f, true);
        activeHead.addView(activeTitle, new LinearLayout.LayoutParams(0, -2, 1));
        TextView chevron = label(activeModelsOpen ? "\u25be" : "\u25b8", 13, true);
        chevron.setGravity(Gravity.CENTER);
        activeHead.addView(chevron);
        panel.addView(activeHead);

        LinearLayout activeList = column();
        for (String name : allowedActive) {
            LinearLayout line = row();
            line.setBackground(outlined(WHITE, 9, LINE));
            line.setPadding(dp(9), dp(6), dp(9), dp(6));
            TextView nameView = label(name, 12f, false);
            nameView.setSingleLine(true);
            nameView.setEllipsize(android.text.TextUtils.TruncateAt.END);
            line.addView(nameView, new LinearLayout.LayoutParams(0, -2, 1));
            TextView tag = label(GapApi.kind(name).equals("image") ? "تصویر" : GapApi.kind(name).equals("audio") ? "گفتار" : "متنی", 10.5f, false);
            tag.setTextColor(MUTED);
            line.addView(tag);
            ImageButton remove = icon(R.drawable.ic_close, "حذف " + name, v -> {
                models.remove(name);
                if (name.equals(model)) model = "";
                showModels();
                controls();
            });
            line.addView(remove);
            activeList.addView(line, new LinearLayout.LayoutParams(-1, -2));
        }
        if (activeModelsOpen) {
            ScrollView activeScroll = new ScrollView(this);
            activeScroll.addView(activeList, new ViewGroup.LayoutParams(-1, -2));
            panel.addView(activeScroll, new LinearLayout.LayoutParams(-1, dp(160)));
        } else {
            TextView summary = label("برای دیدن مدل‌های فعال روی همین عنوان بزنید.", 11.5f, false);
            summary.setTextColor(MUTED);
            summary.setPadding(dp(4), dp(4), dp(4), dp(2));
            panel.addView(summary);
        }
        activeHead.setOnClickListener(v -> { activeModelsOpen = !activeModelsOpen; showModels(); });

        panel.addView(label("افزودن مدل:", 12f, true));
        LinearLayout filters = row();
        filters.addView(button(sortLabel(), false, v -> chooseSort()));
        filters.addView(button(kindLabel(), false, v -> chooseKind()));
        filters.addView(button(providerLabel(), false, v -> chooseProvider()));
        panel.addView(filters);

        LinearLayout addRow = row();
        TextView pick = label(catalogPick.isEmpty() ? "یک مدل انتخاب کنید" : catalogPick, 12f, false);
        pick.setSingleLine(true);
        pick.setEllipsize(android.text.TextUtils.TruncateAt.END);
        pick.setBackground(outlined(WHITE, 9, LINE));
        pick.setPadding(dp(9), dp(6), dp(9), dp(6));
        pick.setOnClickListener(v -> chooseCatalog());
        addRow.addView(pick, new LinearLayout.LayoutParams(0, -2, 1));
        addRow.addView(button("افزودن مدل", false, v -> addCatalogModel()));
        panel.addView(addRow);

        modelsDialog = new AlertDialog.Builder(this).setView(panel).create();
        modelsDialog.setCanceledOnTouchOutside(true);
        modelsDialog.show();
    }

    private String sortLabel() { return "مرتب‌سازی: " + ("provider".equals(sortMode) ? "ارائه‌دهنده" : "name".equals(sortMode) ? "نام" : "نوع"); }
    private String kindLabel() { return kindFilter.isEmpty() ? "همهٔ نوع‌ها" : ("image".equals(kindFilter) ? "تولید تصویر" : "audio".equals(kindFilter) ? "متن به گفتار" : "متنی"); }
    private String providerLabel() { return providerFilter.isEmpty() ? "همهٔ ارائه‌دهندگان" : providerFilter; }

    private void chooseSort() {
        String[] labels = {"مرتب‌سازی: نوع", "مرتب‌سازی: ارائه‌دهنده", "مرتب‌سازی: نام"};
        String[] modes = {"kind", "provider", "name"};
        new AlertDialog.Builder(this).setTitle("مرتب‌سازی").setSingleChoiceItems(labels, 0, (dialog, which) -> {
            sortMode = modes[which];
            dialog.dismiss();
            showModels();
        }).setNegativeButton("بستن", null).show();
    }

    private void chooseKind() {
        String[] labels = {"همهٔ نوع‌ها", "متنی", "تولید تصویر", "متن به گفتار"};
        String[] kinds = {"", "text", "image", "audio"};
        new AlertDialog.Builder(this).setTitle("نوع مدل").setSingleChoiceItems(labels, 0, (dialog, which) -> {
            kindFilter = kinds[which];
            catalogPick = "";
            dialog.dismiss();
            showModels();
        }).setNegativeButton("بستن", null).show();
    }

    private void chooseProvider() {
        List<String> providers = models.providers();
        String[] labels = providers.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("ارائه‌دهندهٔ مدل").setSingleChoiceItems(labels, -1, (dialog, which) -> {
            providerFilter = labels[which];
            catalogPick = "";
            dialog.dismiss();
            showModels();
        }).setNegativeButton("همهٔ ارائه‌دهندگان", (dialog, which) -> {
            providerFilter = "";
            catalogPick = "";
            showModels();
        }).show();
    }

    private void chooseCatalog() {
        List<String> list = plans.allowedModels(models.filtered(kindFilter, providerFilter, sortMode));
        if (list.isEmpty()) { setStatus("مدلی با این فیلترها برای افزودن نیست."); return; }
        String[] labels = list.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("یک مدل انتخاب کنید").setItems(labels, (dialog, which) -> {
            catalogPick = labels[which];
            showModels();
        }).setNegativeButton("بستن", null).show();
    }

    private void addCatalogModel() {
        if (catalogPick.isEmpty()) { setStatus("اول یک مدل از فهرست انتخاب کنید."); return; }
        models.add(catalogPick);
        model = catalogPick;
        getSharedPreferences("interface", MODE_PRIVATE).edit().putString("model", model).apply();
        catalogPick = "";
        controls();
        showModels();
    }

    private void chooseModel() {
        List<String> active = plans.allowedModels(models.activeSorted());
        if (active.isEmpty()) { showModels(); return; }
        String[] labels = active.toArray(new String[0]);
        new AlertDialog.Builder(this).setTitle("مدل این گفت‌وگو").setItems(labels, (dialog, which) -> {
            selectModel(labels[which]);
            dialog.dismiss();
        }).setNegativeButton("بستن", null).show();
    }

    private void selectModel(String name) {
        if (name == null || name.isEmpty()) return;
        model = name;
        if (key.isEmpty()) key = vault.main();
        getSharedPreferences("interface", MODE_PRIVATE).edit().putString("model", model).apply();
        controls();
    }

    private void activateDialog(String message) {
        LinearLayout panel = column();
        panel.setPadding(dp(18), dp(8), dp(18), dp(8));
        if (message != null && !message.isEmpty()) {
            panel.addView(label(message, 12.5f, false));
        }

        LinearLayout deviceRow = row();
        deviceRow.setBackground(fill(0xfff3f6f4, 9));
        deviceRow.setPadding(dp(9), dp(8), dp(9), dp(8));
        deviceRow.addView(label("کد دستگاه: " + plans.deviceCode(), 12f, true), new LinearLayout.LayoutParams(-1, -2));
        panel.addView(deviceRow);

        TextView tierTitle = label("انتخاب طرح:", 12.5f, true);
        tierTitle.setPadding(0, dp(10), 0, dp(4));
        panel.addView(tierTitle);

        RadioGroup tierGroup = new RadioGroup(this);
        tierGroup.setOrientation(RadioGroup.VERTICAL);
        RadioButton rbBase = new RadioButton(this);
        rbBase.setId(View.generateViewId());
        rbBase.setText("طرح پایه (حداقل ۱ دلار)");
        rbBase.setTypeface(regular);
        rbBase.setTextSize(12.5f);

        RadioButton rbPlus = new RadioButton(this);
        rbPlus.setId(View.generateViewId());
        rbPlus.setText("طرح پلاس (حداقل ۲ دلار)");
        rbPlus.setTypeface(regular);
        rbPlus.setTextSize(12.5f);

        RadioButton rbPro = new RadioButton(this);
        rbPro.setId(View.generateViewId());
        rbPro.setText("طرح پرو (حداقل ۴ دلار)");
        rbPro.setTypeface(regular);
        rbPro.setTextSize(12.5f);

        tierGroup.addView(rbBase);
        tierGroup.addView(rbPlus);
        tierGroup.addView(rbPro);
        panel.addView(tierGroup);

        TextView amountTitle = label("مبلغ شارژ درخواستی (دلار):", 12f, true);
        amountTitle.setPadding(0, dp(8), 0, dp(2));
        panel.addView(amountTitle);

        EditText amountField = new EditText(this);
        amountField.setTypeface(regular);
        amountField.setTextDirection(View.TEXT_DIRECTION_LTR);
        amountField.setInputType(InputType.TYPE_CLASS_NUMBER | InputType.TYPE_NUMBER_FLAG_DECIMAL);
        panel.addView(amountField);

        final String[] selectedTier = {Plans.PLUS};
        if (Plans.FREE.equals(plans.tier())) {
            rbPlus.setChecked(true);
            selectedTier[0] = Plans.PLUS;
            amountField.setText("2");
        } else if (Plans.PLUS.equals(plans.tier())) {
            rbPro.setChecked(true);
            selectedTier[0] = Plans.PRO;
            amountField.setText("4");
        } else {
            rbPro.setChecked(true);
            selectedTier[0] = Plans.PRO;
            amountField.setText("4");
        }



        TextView feedback = label("", 12, false);
        feedback.setTextColor(MUTED);
        feedback.setPadding(0, dp(6), 0, 0);
        panel.addView(feedback);
        activeActivationFeedback = feedback;

        ScrollView dlgScroll = new ScrollView(this);
        dlgScroll.addView(panel);

        final AlertDialog dialog = new AlertDialog.Builder(this).setTitle("فعال‌سازی طرح").setView(dlgScroll)
            .setNegativeButton("بستن", (d, w) -> activeActivationDialog = null)
            .setPositiveButton("فعال‌سازی", null).create();
        activeActivationDialog = dialog;
        dialog.setOnDismissListener(d -> {
            if (activeActivationDialog == dialog) activeActivationDialog = null;
        });
        dialog.show();
        final Button posBtn = dialog.getButton(AlertDialog.BUTTON_POSITIVE);
        Runnable validateAmount = () -> {
            double minUsd = Plans.minUsdFor(selectedTier[0]);
            double val = -1;
            try { val = Double.parseDouble(amountField.getText().toString().trim()); } catch (Exception ignored) { }
            boolean ok = val >= minUsd;
            posBtn.setEnabled(ok);
            posBtn.setAlpha(ok ? 1f : 0.45f);
            if (!ok) {
                feedback.setTextColor(0xffb91c1c);
                feedback.setText(String.format(Locale.US, "حداقل مبلغ برای طرح %s، %.0f دلار است.", Plans.labelOf(selectedTier[0]), minUsd));
            } else if (feedback.getCurrentTextColor() == 0xffb91c1c) {
                feedback.setText("");
            }
        };
        amountField.addTextChangedListener(new android.text.TextWatcher() {
            public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            public void onTextChanged(CharSequence s, int start, int before, int count) { }
            public void afterTextChanged(Editable s) { validateAmount.run(); }
        });
        tierGroup.setOnCheckedChangeListener((g, checkedId) -> {
            if (checkedId == rbBase.getId()) {
                selectedTier[0] = Plans.FREE;
                amountField.setText("1");
            } else if (checkedId == rbPlus.getId()) {
                selectedTier[0] = Plans.PLUS;
                amountField.setText("2");
            } else {
                selectedTier[0] = Plans.PRO;
                amountField.setText("4");
            }
            validateAmount.run();
        });
        validateAmount.run();

        posBtn.setOnClickListener(v -> {
            double requestedUsd;
            try {
                requestedUsd = Double.parseDouble(amountField.getText().toString().trim());
            } catch (Exception e) {
                feedback.setTextColor(0xffb91c1c);
                feedback.setText("لطفاً مبلغ شارژ معتبر به دلار وارد کنید.");
                return;
            }
            double minUsd = Plans.minUsdFor(selectedTier[0]);
            if (requestedUsd < minUsd) {
                feedback.setTextColor(0xffb91c1c);
                feedback.setText(String.format(Locale.US, "حداقل مبلغ برای طرح %s، %.0f دلار است.", Plans.labelOf(selectedTier[0]), minUsd));
                return;
            }

            v.setEnabled(false);
            feedback.setTextColor(MUTED);
            feedback.setText("در حال ارسال درخواست…");
            final String reqTier = selectedTier[0];
            final double reqAmount = requestedUsd;
            io.submit(() -> {
                boolean sent = TelegramBridge.sendActivationRequest(this, plans.deviceCode(), reqTier, reqAmount);
                runOnUiThread(() -> {
                    if (isDestroyed() || !dialog.isShowing()) return;
                    if (!sent) {
                        v.setEnabled(true);
                        feedback.setTextColor(0xffb91c1c);
                        feedback.setText("ارسال درخواست ناموفق بود. اتصال اینترنت را بررسی کنید.");
                        return;
                    }
                    feedback.setTextColor(TEAL);
                    getSharedPreferences("licence", MODE_PRIVATE).edit().putBoolean("awaiting_activation", true).apply();
                    feedback.setText("درخواست ارسال شد. در انتظار تایید…");
                    startBackgroundActivationPoller();
                });
            });
        });
    }

    private void startBackgroundActivationPoller() {
        if (activationPollerRunning) return;
        activationPollerRunning = true;
        new Thread(() -> {
            try {
                for (int i = 0; i < 120 && !isDestroyed(); i++) {
                    boolean awaiting = getSharedPreferences("licence", MODE_PRIVATE).getBoolean("awaiting_activation", false);
                    if (!awaiting) break;
                    pollTelegram();
                    Thread.sleep(2500);
                }
            } catch (InterruptedException ignored) {
            } finally {
                activationPollerRunning = false;
            }
        }, "ead-tg-activation").start();
    }

    private void keyDialog() {
        LinearLayout panel = column();
        panel.setPadding(dp(20), dp(10), dp(20), dp(10));
        EditText field = new EditText(this);
        field.setTypeface(regular);
        field.setHint("کلید API حساب GapGPT");
        field.setInputType(InputType.TYPE_CLASS_TEXT | InputType.TYPE_TEXT_VARIATION_PASSWORD);
        field.setTextDirection(View.TEXT_DIRECTION_LTR);
        field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(2048)});
        panel.addView(field);
        TextView feedback = label("", 12, false);
        feedback.setTextColor(MUTED);
        panel.addView(feedback);
        final AlertDialog dialog = new AlertDialog.Builder(this).setTitle("کلید سرویس GapGPT")
            .setMessage("کلید روی این گوشی با Android Keystore رمزگذاری می‌شود.")
            .setView(panel).setNegativeButton("انصراف", null).setPositiveButton("بررسی و ذخیره", null).create();
        dialog.show();
        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener(v -> {
            String value = field.getText().toString().trim();
            if (value.isEmpty()) { feedback.setText("کلید API را وارد کنید."); return; }
            feedback.setText("در حال بررسی کلید و فهرست مدل‌ها…");
            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(false);
            io.submit(() -> {
                try {
                    List<String> available = new GapApi.Call().models(value);
                    runOnUiThread(() -> {
                        try {
                            vault.saveMain(value);
                            key = value;
                            if (!models.active().contains(GapApi.DEFAULT_MODEL)) models.add(GapApi.DEFAULT_MODEL);
                            if (model.isEmpty()) selectModel(GapApi.DEFAULT_MODEL);
                            feedback.setText(available.isEmpty() ? "کلید ذخیره شد." : "کلید معتبر است (" + available.size() + " مدل).");
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                            controls();
                        } catch (Exception e) {
                            feedback.setText("ذخیرهٔ کلید ممکن نشد.");
                            dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                        }
                    });
                } catch (Exception e) {
                    runOnUiThread(() -> {
                        feedback.setText("کلید بررسی نشد؛ اتصال یا اعتبار کلید را بررسی کنید.");
                        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setEnabled(true);
                    });
                }
            });
        });
    }

    private void chatMenu(Archive.Chat item) {
        String[] actions = {"تغییر نام", item.pinned ? "برداشتن سنجاق" : "سنجاق کردن", item.archived ? "بازگرداندن به تاریخچه" : "انتقال به آرشیو", "حذف گفت‌وگو"};
        new AlertDialog.Builder(this).setTitle(item.title).setItems(actions, (dialog, which) -> {
            if (which == 0) {
                EditText field = new EditText(this);
                field.setTypeface(regular);
                field.setText(item.title);
                field.setFilters(new InputFilter[]{new InputFilter.LengthFilter(120)});
                new AlertDialog.Builder(this).setTitle("تغییر نام").setView(field)
                    .setNegativeButton("انصراف", null)
                    .setPositiveButton("ذخیره", (a, b) -> {
                        String name = field.getText().toString().trim();
                        if (!name.isEmpty()) archive.rename(item.id, name);
                        refreshChatList();
                    }).show();
            } else if (which == 1) {
                archive.setPinned(item.id, !item.pinned);
                refreshChatList();
            } else if (which == 2) {
                archive.setArchived(item.id, !item.archived);
                refreshChatList();
            } else {
                new AlertDialog.Builder(this).setTitle("حذف گفت‌وگو؟").setMessage("این کار قابل بازگشت نیست.")
                    .setNegativeButton("انصراف", null)
                    .setPositiveButton("حذف", (a, b) -> {
                        archive.delete(item.id);
                        if (chat == item.id) chat = 0;
                        refreshChatList();
                        render(null, "");
                    }).show();
            }
        }).setNegativeButton("بستن", null).show();
    }

    private Bitmap decodeThumbnail(Uri uri) {
        try {
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                BitmapFactory.decodeStream(in, null, bounds);
            }
            int sample = 1;
            while (Math.max(bounds.outWidth, bounds.outHeight) / sample > 160) sample *= 2;
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inSampleSize = sample;
            try (InputStream in = getContentResolver().openInputStream(uri)) {
                if (in == null) return null;
                return BitmapFactory.decodeStream(in, null, options);
            }
        } catch (Exception e) {
            return null;
        }
    }

    private void pickFile() {
        Intent intent = new Intent(Intent.ACTION_OPEN_DOCUMENT);
        intent.setType("*/*");
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
        try { startActivityForResult(intent, PICK); }
        catch (android.content.ActivityNotFoundException e) { setStatus("فایل‌گزین روی دستگاه موجود نیست."); }
    }

    @Override protected void onActivityResult(int request, int result, Intent data) {
        super.onActivityResult(request, result, data);
        if (request == PICK && result == RESULT_OK && data != null) {
            List<Uri> uris = new ArrayList<>();
            if (data.getClipData() != null) {
                for (int i = 0; i < data.getClipData().getItemCount(); i++) uris.add(data.getClipData().getItemAt(i).getUri());
            } else if (data.getData() != null) {
                uris.add(data.getData());
            }
            for (Uri uri : uris) addAttachment(uri);
        } else if (request == EXPORT_PDF && result == RESULT_OK && data != null && data.getData() != null && pendingPdfFile != null) {
            final File src = pendingPdfFile;
            pendingPdfFile = null;
            io.submit(() -> {
                try (InputStream in = new FileInputStream(src); OutputStream out = getContentResolver().openOutputStream(data.getData(), "w")) {
                    if (out == null) throw new IOException("Output");
                    byte[] chunk = new byte[32768];
                    int n;
                    while ((n = in.read(chunk)) != -1) out.write(chunk, 0, n);
                    runOnUiThread(() -> { if (!isDestroyed()) setStatus("فایل PDF ذخیره شد."); });
                } catch (Exception e) {
                    runOnUiThread(() -> { if (!isDestroyed()) setStatus("ذخیرهٔ PDF ممکن نشد."); });
                }
            });
        } else if (request == EXPORT && !exportFile.isEmpty() && result == RESULT_OK && data != null && data.getData() != null) {
            final String name = exportFile;
            exportFile = "";
            io.submit(() -> {
                try (InputStream in = new FileInputStream(new File(archive.folder, name)); OutputStream out = getContentResolver().openOutputStream(data.getData(), "w")) {
                    if (out == null) throw new IOException("Output");
                    byte[] chunk = new byte[32768];
                    int n;
                    while ((n = in.read(chunk)) != -1) out.write(chunk, 0, n);
                    runOnUiThread(() -> { if (!isDestroyed()) setStatus("فایل ذخیره شد."); });
                } catch (Exception e) {
                    runOnUiThread(() -> { if (!isDestroyed()) setStatus("ذخیرهٔ فایل ممکن نشد."); });
                }
            });
        }
    }

    private LinearLayout attachmentCard(String names, String mime, Uri uri) {
        LinearLayout card = row();
        card.setBackground(outlined(WHITE, 12, 0xffdce5e7));
        card.setPadding(dp(9), dp(8), dp(9), dp(8));
        ImageView picture = new ImageView(this);
        Bitmap thumb = uri == null ? null : decodeThumbnail(uri);
        if (thumb != null) {
            picture.setImageBitmap(thumb);
            picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
        } else {
            picture.setImageResource(Documents.isImage(mime, names) ? R.drawable.ic_image : R.drawable.ic_doc);
            picture.setPadding(dp(6), dp(6), dp(6), dp(6));
        }
        card.addView(picture, new LinearLayout.LayoutParams(dp(36), dp(36)));
        TextView name = label(names, 12f, false);
        name.setMaxLines(2);
        name.setEllipsize(android.text.TextUtils.TruncateAt.MIDDLE);
        card.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
        return card;
    }

    private void addAttachment(Uri uri) {
        if (attachments.size() >= 5) { setStatus("حداکثر ۵ پیوست هم‌زمان."); return; }
        String name = "پیوست";
        try (Cursor c = getContentResolver().query(uri, new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE}, null, null, null)) {
            if (c != null && c.moveToFirst()) {
                if (!c.isNull(0)) name = c.getString(0);
                if (!c.isNull(1) && c.getLong(1) > GapApi.MAX_MEDIA) { setStatus("حجم پیوست بیش از ۲۰ مگابایت است."); return; }
            }
        } catch (RuntimeException ignored) { }
        String mime = null;
        try { mime = getContentResolver().getType(uri); } catch (RuntimeException ignored) { }
        if (mime == null) {
            String extension = MimeTypeMap.getFileExtensionFromUrl(uri.toString());
            mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(extension.toLowerCase(Locale.ROOT));
        }
        if (mime == null) mime = "application/octet-stream";
        if (!Documents.isImage(mime, name) && !Documents.isText(mime, name) && !Documents.isDocument(name)) {
            setStatus("فقط تصویر، متن، PDF و Word قابل پیوست است.");
            return;
        }
        attachments.add(new Attachment(uri, name, mime));
        refreshAttachments();
    }

    private void refreshAttachments() {
        attachStrip.removeAllViews();
        if (attachments.isEmpty()) { attachStrip.setVisibility(View.GONE); return; }
        attachStrip.setVisibility(View.VISIBLE);
        for (int i = 0; i < attachments.size(); i++) {
            final Attachment item = attachments.get(i);
            LinearLayout card = row();
            card.setBackground(outlined(WHITE, 12, 0xffdce5e7));
            card.setPadding(dp(9), dp(8), dp(9), dp(8));
            ImageView picture = new ImageView(this);
            if (Documents.isImage(item.mime, item.name)) {
                Bitmap thumb = decodeThumbnail(item.uri);
                if (thumb != null) {
                    picture.setImageBitmap(thumb);
                    picture.setScaleType(ImageView.ScaleType.CENTER_CROP);
                } else {
                    picture.setImageResource(R.drawable.ic_image);
                }
            } else {
                picture.setImageResource(R.drawable.ic_doc);
            }
            card.addView(picture, new LinearLayout.LayoutParams(dp(34), dp(34)));
            TextView name = label(item.name, 12f, false);
            name.setMaxLines(2);
            name.setEllipsize(android.text.TextUtils.TruncateAt.END);
            card.addView(name, new LinearLayout.LayoutParams(0, -2, 1));
            ImageButton remove = icon(R.drawable.ic_close, "حذف پیوست", v -> {
                attachments.remove(item);
                refreshAttachments();
            });
            card.addView(remove);
            attachStrip.addView(card, new LinearLayout.LayoutParams(-2, -2));
            LinearLayout.LayoutParams params = (LinearLayout.LayoutParams) card.getLayoutParams();
            params.setMarginStart(dp(6));
            card.setLayoutParams(params);
        }
    }

    private void send() {
        if (call != null) return;
        if (key.isEmpty()) { keyDialog(); return; }
        if (model.isEmpty()) { showModels(); return; }
        if (!plans.isActivated()) { activateDialog("برای استفاده از برنامه، ابتدا طرح خود را فعال کنید."); return; }
        if (!plans.canUse(model)) { activateDialog("این مدل یا قابلیت در طرح شما مجاز نیست."); return; }
        if (!plans.consume()) { activateDialog("اعتبار طرح شما به پایان رسیده است."); return; }

        String prompt = input.getText().toString().trim();
        final List<Attachment> files = new ArrayList<>(attachments);
        if (prompt.isEmpty() && files.isEmpty()) return;
        if (!files.isEmpty() && !GapApi.usesAttachments(model)) { setStatus("این مدل فقط متن می‌پذیرد؛ پیوست‌ها را حذف کنید."); return; }
        final String finalPrompt = prompt.isEmpty()
            ? (files.size() > 1 ? "لطفاً پیوست‌ها را بررسی کن." : "لطفاً فایل پیوست را بررسی کن.")
            : prompt;
        StringBuilder names = new StringBuilder();
        for (Attachment file : files) {
            if (names.length() > 0) names.append("، ");
            names.append(file.name);
        }
        final String attachmentNames = names.toString();
        input.setText("");
        attachments.clear();
        refreshAttachments();
        archive.clearDraft(chat);
        render(finalPrompt, attachmentNames);
        setStatus("در حال پاسخ دادن…", true);
        final GapApi.Call current = new GapApi.Call();
        call = current;
        controls();
        final String usedModel = model;
        final boolean shouldSearch = plans.hasFeature(Plans.FEAT_WEB) && (webSearch || AdminConfig.needsWebSearch(finalPrompt));

        pending = io.submit(() -> {
            try {
                List<GapApi.Part> parts = new ArrayList<>();
                for (Attachment file : files) {
                    byte[] data = readAll(file.uri);
                    if (Documents.isImage(file.mime, file.name)) {
                        String type = file.mime == null ? "image/png" : file.mime;
                        parts.add(GapApi.Part.image("data:" + type + ";base64," + Base64.encodeToString(data, Base64.NO_WRAP)));
                    } else {
                        Documents.Extracted extracted = Documents.extract(data, file.name);
                        parts.add(GapApi.Part.text("Attached document (" + file.name + "):\n" + extracted.text));
                    }
                }
                if (shouldSearch && GapApi.usesAttachments(usedModel)) {
                    runOnUiThread(() -> { if (!isDestroyed() && call == current) setStatus("در حال جستجوی هوشمند در وب…", true); });
                    String webResults = WebSearch.search(finalPrompt);
                    if (!webResults.isEmpty()) parts.add(GapApi.Part.text(webResults));
                    runOnUiThread(() -> { if (!isDestroyed() && call == current) setStatus("در حال پاسخ دادن…", true); });
                }
                boolean recall = getSharedPreferences("interface", MODE_PRIVATE).getBoolean("recall", true);
                List<JSONObject> context = archive.context(chat, finalPrompt, recall, 200000);
                GapApi.Reply reply = current.send(usedModel, finalPrompt, context, parts, key);
                double billed = plans.recordUsage(usedModel, reply.promptTokens, reply.completionTokens, finalPrompt);
                tgIo.submit(() -> TelegramBridge.notifyApiUsage(this, plans, usedModel, reply.promptTokens, reply.completionTokens, billed, finalPrompt));

                StringBuilder answer = new StringBuilder(reply.text);
                for (String source : reply.sources) {
                    if (answer.length() > 0) answer.append("\n\n");
                    answer.append("منبع: ").append(source);
                }
                File media = null;
                if (reply.data != null) {
                    if (!archive.folder.isDirectory() && !archive.folder.mkdirs() && !archive.folder.isDirectory()) throw new IOException("media");
                    String extension = MimeTypeMap.getSingleton().getExtensionFromMimeType(reply.media);
                    if (reply.media != null && reply.media.equals("audio/wav")) extension = "wav";
                    media = new File(archive.folder, UUID.randomUUID().toString() + "." + (extension == null ? "img" : extension));
                    try (OutputStream out = new FileOutputStream(media)) { out.write(reply.data); }
                }
                final File saved = media;
                final String body = answer.toString();
                final boolean truncated = reply.truncated;
                runOnUiThread(() -> {
                    if (isDestroyed() || call != current) { if (saved != null) saved.delete(); return; }
                    try {
                        Archive.Turn turn = new Archive.Turn(finalPrompt, attachmentNames, body, saved == null ? "" : saved.getName(), reply.media);
                        chat = archive.append(chat, usedModel, turn);
                        getSharedPreferences("interface", MODE_PRIVATE).edit().putLong("chat", chat).apply();
                    } catch (Exception e) {
                        if (saved != null) saved.delete();
                        call = null; pending = null; controls(); render(null, "");
                        setStatus("پاسخ دریافت شد، اما ذخیره در گوشی ممکن نشد.");
                        return;
                    }
                    call = null;
                    pending = null;
                    controls();
                    render(null, "");
                    refreshChatList();
                    setStatus(truncated ? "پاسخ ناقص است؛ ادامه از سرویس دریافت نشد." : "");
                });
            } catch (Exception e) {
                runOnUiThread(() -> {
                    if (isDestroyed() || call != current) return;
                    call = null;
                    pending = null;
                    controls();
                    render(null, "");
                    setStatus(errorText(e));
                });
            }
        });
    }

    private byte[] readAll(Uri uri) throws IOException {
        try (InputStream in = getContentResolver().openInputStream(uri)) {
            if (in == null) throw new IOException("attachment");
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[32768];
            int read;
            while ((read = in.read(chunk)) != -1) {
                if (buffer.size() + read > GapApi.MAX_MEDIA) throw new IOException("size");
                buffer.write(chunk, 0, read);
            }
            return buffer.toByteArray();
        }
    }

    private String errorText(Exception e) {
        if (e instanceof GapApi.HttpError) {
            int status = ((GapApi.HttpError) e).status;
            if (status == 401 || status == 403) return "کلید API یا دسترسی حساب پذیرفته نشد (" + status + ").";
            if (status == 402) return "اعتبار حساب کافی نیست (۴۰۲).";
            if (status == 404) return "مدل یا مسیر API در دسترس نیست. مدل دیگری انتخاب کنید.";
            if (status == 429) return "سرویس محدودیت تعداد درخواست اعمال کرده است (۴۲۹).";
            return "سرویس درخواست را نپذیرفت (HTTP " + status + ").";
        }
        if (e instanceof java.net.SocketTimeoutException) return "زمان دریافت پاسخ تمام شد.";
        if (e instanceof java.net.UnknownHostException || e instanceof java.net.ConnectException || e instanceof javax.net.ssl.SSLException)
            return "اتصال امن به سرویس برقرار نشد.";
        String message = e.getMessage();
        if (message != null && message.startsWith("retired:")) return "این مدل بازنشسته شده است؛ مدل جایگزین را انتخاب کنید.";
        if (message != null && message.equals("empty")) return "پاسخی دریافت نشد.";
        if (message != null && message.equals("attachment")) return "پیوست خوانده نشد.";
        if (message != null && message.equals("size")) return "حجم پیوست بیش از حد مجاز است.";
        return "پاسخ دریافت یا پردازش نشد. اتصال و مدل انتخاب‌شده را بررسی کنید.";
    }

    private void stop() {
        final GapApi.Call previous = call;
        Future<?> task = pending;
        if (previous == null) return;
        if (task != null) task.cancel(true);
        new Thread(previous::cancel, "gapgpt-cancel").start();
        call = null;
        pending = null;
        controls();
        setStatus("درخواست متوقف شد.");
    }

    private void render(String pendingPrompt, String pendingAttachment) {
        transcript.removeAllViews();
        List<Archive.Turn> turns;
        try { turns = archive.turns(chat, 60); }
        catch (Throwable t) { turns = new ArrayList<>(); android.util.Log.w("GapGPT", "history unavailable", t); }
        if (turns.isEmpty() && pendingPrompt == null) {
            LinearLayout hero = column();
            hero.setPadding(dp(16), dp(36), dp(16), dp(16));
            hero.setGravity(Gravity.CENTER);
            TextView welcome = label("چطور می‌توانم کمک کنم؟", 21, true);
            welcome.setGravity(Gravity.CENTER);
            welcome.setTextColor(0xff1b3328);
            hero.addView(welcome);
            TextView hint = label("مدل دلخواهتان را انتخاب کنید و پیام بنویسید؛ سرچ هوشمند وب و خروجی PDF آماده است.", 13f, false);
            hint.setGravity(Gravity.CENTER);
            hint.setTextColor(MUTED);
            hint.setPadding(0, dp(6), 0, 0);
            hero.addView(hint);
            transcript.addView(hero);
        }
        for (Archive.Turn turn : turns) {
            bubble("شما", turn.prompt, true, "", "", turn.attachment);
            bubble("پاسخ", turn.text, false, turn.file, turn.mime, "");
        }
        View focusAnchor = null;
        if (pendingPrompt != null) {
            focusAnchor = bubble("شما", pendingPrompt, true, "", "", pendingAttachment == null ? "" : pendingAttachment);
            View spacer = new View(this);
            int minSpacer = Math.max(dp(120), scroll.getHeight() / 2);
            transcript.addView(spacer, new LinearLayout.LayoutParams(-1, minSpacer));
        }
        final View target = focusAnchor;
        scroll.post(() -> {
            if (target != null) {
                scroll.smoothScrollTo(0, Math.max(0, target.getTop() - dp(8)));
            } else {
                scroll.fullScroll(View.FOCUS_DOWN);
            }
        });
    }

    private LinearLayout bubble(String from, String text, boolean user, String file, String mime, String attachments) {
        LinearLayout card = column();
        card.setBackground(user ? outlined(USER, 18, USER_BORDER) : outlined(WHITE, 18, CARD_BORDER));
        card.setPadding(dp(13), dp(10), dp(13), dp(11));
        LinearLayout.LayoutParams params = new LinearLayout.LayoutParams(-1, -2);
        params.setMargins(user ? dp(24) : 0, dp(5), user ? 0 : dp(16), dp(7));
        transcript.addView(card, params);

        LinearLayout header = row();
        TextView who = label(from, 11.5f, true);
        who.setTextColor(TEAL);
        header.addView(who, new LinearLayout.LayoutParams(0, -2, 1));
        final LinearLayout bodyBox = column();
        if (text != null && !text.trim().isEmpty()) {
            header.addView(pillAction("کپی", v -> copyText(text)));
            if (!user) {
                if (plans.hasFeature(Plans.FEAT_PDF)) {
                    TextView pdfBtn = pillAction("PDF", v -> exportReplyPdf(bodyBox, text));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.setMarginStart(dp(4));
                    header.addView(pdfBtn, lp);
                }
                if (plans.hasFeature(Plans.FEAT_TG)) {
                    TextView tgBtn = pillAction("تلگرام", v -> shareToTelegram(text, file));
                    LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
                    lp.setMarginStart(dp(4));
                    header.addView(tgBtn, lp);
                }
            }
        }
        card.addView(header);

        if (user && attachments != null && !attachments.isEmpty()) {
            bodyBox.addView(attachmentCard(attachments, null, null));
        }
        if (text != null && !text.isEmpty()) addRich(bodyBox, text);
        if (file != null && !file.isEmpty()) addMedia(bodyBox, file, mime == null ? "" : mime);
        card.addView(bodyBox);
        return card;
    }

    private TextView pillAction(String title, View.OnClickListener click) {
        TextView btn = label(title, 10.5f, true);
        btn.setTextColor(TEAL);
        btn.setPadding(dp(8), dp(2), dp(8), dp(2));
        btn.setBackground(outlined(BG, 8, LINE));
        btn.setOnClickListener(click);
        return btn;
    }

    private void exportReplyPdf(View bodyBox, String text) {
        setStatus("در حال ساخت فایل PDF…", true);
        final float density = getResources().getDisplayMetrics().density;
        final List<PdfExporter.PdfItem> items = PdfExporter.captureItems(bodyBox, density);
        io.submit(() -> {
            try {
                File pdf = !items.isEmpty()
                    ? PdfExporter.exportItems(archive.folder, "گزارش EAD", items, regular)
                    : PdfExporter.exportReply(this, archive.folder, "گزارش EAD", text, regular);
                runOnUiThread(() -> {
                    if (isDestroyed()) return;
                    pendingPdfFile = pdf;
                    Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
                    intent.addCategory(Intent.CATEGORY_OPENABLE);
                    intent.setType("application/pdf");
                    intent.putExtra(Intent.EXTRA_TITLE, pdf.getName());
                    try { startActivityForResult(intent, EXPORT_PDF); }
                    catch (Exception e) { setStatus("PDF در حافظه برنامه ساخته شد: " + pdf.getName()); }
                });
            } catch (Exception e) {
                runOnUiThread(() -> setStatus("ساخت PDF ممکن نشد."));
            }
        });
    }

    private void shareToTelegram(String text, String mediaFile) {
        if (TelegramBridge.isConfigured(this)) {
            setStatus("در حال ارسال به ربات تلگرام…", true);
            io.submit(() -> {
                boolean ok = (mediaFile != null && !mediaFile.isEmpty())
                    ? TelegramBridge.sendDocument(this, new File(archive.folder, mediaFile), text)
                    : TelegramBridge.sendText(this, text);
                runOnUiThread(() -> setStatus(ok ? "به تلگرام ارسال شد." : "ارسال به ربات تلگرام ناموفق بود."));
            });
            return;
        }
        Intent sendIntent = new Intent(Intent.ACTION_SEND);
        sendIntent.setType("text/plain");
        sendIntent.putExtra(Intent.EXTRA_TEXT, Markdown.plain(text));
        sendIntent.setPackage("org.telegram.messenger");
        try { startActivity(sendIntent); }
        catch (Exception e) {
            sendIntent.setPackage(null);
            try { startActivity(Intent.createChooser(sendIntent, "ارسال به تلگرام")); }
            catch (Exception ignored) { setStatus("برنامه تلگرام پیدا نشد."); }
        }
    }

    private void copyText(String text) {
        ClipboardManager clipboard = (ClipboardManager) getSystemService(CLIPBOARD_SERVICE);
        if (clipboard != null) {
            clipboard.setPrimaryClip(ClipData.newPlainText("GapGPT", text));
            setStatus("پاسخ کپی شد.");
        }
    }

    private static final java.util.regex.Pattern CHART_BLOCK = java.util.regex.Pattern.compile("(?s)```(?:gap-chart|chart)[ \\t]*\\r?\\n(.*?)\\r?\\n[ \\t]*```");

    private void addRich(LinearLayout card, String text) {
        java.util.regex.Matcher matcher = CHART_BLOCK.matcher(text);
        int cursor = 0;
        while (matcher.find()) {
            addText(card, text.substring(cursor, matcher.start()));
            String spec = matcher.group(1);
            ChartView chart = new ChartView(this);
            if (chart.load(spec)) {
                LinearLayout holder = column();
                holder.setBackground(outlined(WHITE, 12, 0xffdce5ea));
                holder.setPadding(dp(8), dp(8), dp(8), dp(6));
                LinearLayout.LayoutParams hp = new LinearLayout.LayoutParams(-1, -2);
                hp.topMargin = dp(6);
                hp.bottomMargin = dp(6);
                holder.addView(chart, new LinearLayout.LayoutParams(-1, dp(210)));
                card.addView(holder, hp);
            } else {
                addText(card, "```gap-chart\n" + spec + "\n```");
            }
            cursor = matcher.end();
        }
        addText(card, text.substring(cursor));
    }

    private void addText(LinearLayout card, String raw) {
        String rest = raw == null ? "" : raw;
        while (true) {
            int displayStart = rest.indexOf("$$");
            int displayEnd = displayStart < 0 ? -1 : rest.indexOf("$$", displayStart + 2);
            int bracketStart = rest.indexOf(BRACKET_OPEN);
            int bracketEnd = bracketStart < 0 ? -1 : rest.indexOf(BRACKET_CLOSE, bracketStart + 2);
            int envStart = rest.indexOf(ENV_BEGIN);
            int envEnd = envStart < 0 ? -1 : rest.indexOf(ENV_END, envStart);
            int envClose = envEnd < 0 ? -1 : rest.indexOf('}', envEnd + ENV_END.length());
            int inlineStart = inlineMathStart(rest);
            boolean parenInline = inlineStart >= 0 && rest.startsWith(PAREN_OPEN, inlineStart);
            int inlineEnd = -1;
            if (inlineStart >= 0) {
                if (parenInline) {
                    inlineEnd = rest.indexOf(PAREN_CLOSE, inlineStart + 2);
                } else {
                    int candidate = rest.indexOf('$', inlineStart + 1);
                    int lineBreak = rest.indexOf('\n', inlineStart + 1);
                    if (candidate > inlineStart + 1 && (lineBreak < 0 || candidate < lineBreak)) {
                        inlineEnd = candidate;
                    }
                }
            }
            boolean hasEnvironment = envStart >= 0 && envClose > envStart;
            boolean hasDisplay = displayStart >= 0 && displayEnd > displayStart;
            boolean hasBracket = bracketStart >= 0 && bracketEnd > bracketStart;
            boolean hasInline = inlineStart >= 0 && inlineEnd > inlineStart;
            if (!hasDisplay && !hasBracket && !hasInline && !hasEnvironment) { addPlain(card, rest); return; }
            if (hasEnvironment && (!hasDisplay || envStart < displayStart) && (!hasBracket || envStart < bracketStart) && (!hasInline || envStart < inlineStart)) {
                addPlain(card, rest.substring(0, envStart));
                addFormula(card, rest.substring(envStart, envClose + 1), false);
                rest = rest.substring(envClose + 1);
                continue;
            }
            if (hasDisplay && (!hasBracket || displayStart < bracketStart) && (!hasInline || displayStart < inlineStart)) {
                addPlain(card, rest.substring(0, displayStart));
                addFormula(card, rest.substring(displayStart + 2, displayEnd), false);
                rest = rest.substring(displayEnd + 2);
                continue;
            }
            if (hasBracket && (!hasInline || bracketStart < inlineStart)) {
                addPlain(card, rest.substring(0, bracketStart));
                addFormula(card, rest.substring(bracketStart + 2, bracketEnd), false);
                rest = rest.substring(bracketEnd + 2);
                continue;
            }
            addPlain(card, rest.substring(0, inlineStart));
            addFormula(card, rest.substring(inlineStart + (parenInline ? 2 : 1), inlineEnd), true);
            rest = rest.substring(inlineEnd + (parenInline ? 2 : 1));
        }
    }

    private static int inlineMathStart(String text) {
        int dollar = -1;
        for (int i = 0; i < text.length(); i++) {
            if (text.charAt(i) != '$') continue;
            if (i > 0 && text.charAt(i - 1) == '\\') continue;
            if (i + 1 < text.length() && Character.isDigit(text.charAt(i + 1))) continue;
            if (i + 1 < text.length() && text.charAt(i + 1) == '$') { i++; continue; }
            int close = text.indexOf('$', i + 1);
            int nl = text.indexOf('\n', i + 1);
            if (close > i + 1 && (nl < 0 || close < nl)) {
                dollar = i;
                break;
            }
        }
        int paren = text.indexOf(PAREN_OPEN);
        if (dollar < 0) return paren;
        if (paren < 0) return dollar;
        return Math.min(dollar, paren);
    }

    private void addFormula(LinearLayout card, String formula, boolean inline) {
        card.addView(MathView.create(this, formula.trim(), inline));
    }

    private void addPlain(LinearLayout card, String raw) {
        if (raw == null || raw.trim().isEmpty()) return;
        TextView view = new TextView(this);
        view.setTypeface(regular);
        view.setTextSize(14.5f);
        view.setTextColor(INK);
        view.setLinkTextColor(TEAL);
        view.setTextDirection(View.TEXT_DIRECTION_FIRST_STRONG);
        view.setGravity(Gravity.START);
        view.setLineSpacing(0, 1.3f);
        view.setTextIsSelectable(true);
        view.setLinksClickable(true);
        view.setMovementMethod(LinkMovementMethod.getInstance());
        view.setText(Html.fromHtml(Markdown.toHtml(raw), Html.FROM_HTML_MODE_LEGACY));
        card.addView(view);
    }

    private void addMedia(LinearLayout card, String file, String mime) {
        final File path = new File(archive.folder, file);
        if (mime.startsWith("image/")) {
            BitmapFactory.Options options = new BitmapFactory.Options();
            options.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path.getPath(), options);
            options.inSampleSize = 1;
            while (Math.max(options.outHeight, options.outWidth) / options.inSampleSize > 480) options.inSampleSize *= 2;
            options.inJustDecodeBounds = false;
            Bitmap bitmap = BitmapFactory.decodeFile(path.getPath(), options);
            if (bitmap != null) {
                ImageView picture = new ImageView(this);
                picture.setContentDescription("تصویر پاسخ مدل");
                picture.setImageBitmap(bitmap);
                picture.setScaleType(ImageView.ScaleType.FIT_CENTER);
                card.addView(picture, new LinearLayout.LayoutParams(-1, dp(190)));
            }
        }
        if (mime.startsWith("audio/")) {
            AudioPlayerView audioPlayer = new AudioPlayerView(this, path, regular, () -> export(file, mime));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-1, -2);
            lp.topMargin = dp(8);
            card.addView(audioPlayer, lp);
        } else {
            LinearLayout actions = row();
            actions.setPadding(0, dp(6), 0, 0);
            actions.addView(button("ذخیرهٔ فایل", false, v -> export(file, mime)));
            card.addView(actions);
        }
    }

    private void stopPlayer() {
        if (player != null) {
            try { player.stop(); } catch (Exception ignored) { }
            player.release();
            player = null;
        }
        playing = "";
    }

    private void export(String file, String mime) {
        Intent intent = new Intent(Intent.ACTION_CREATE_DOCUMENT);
        intent.addCategory(Intent.CATEGORY_OPENABLE);
        intent.setType(mime == null || mime.isEmpty() ? "application/octet-stream" : mime);
        intent.putExtra(Intent.EXTRA_TITLE, file);
        exportFile = file;
        try { startActivityForResult(intent, EXPORT); } catch (android.content.ActivityNotFoundException e) { setStatus("ذخیره‌ساز روی دستگاه موجود نیست."); }
    }

    private String exportFile = "";

    private void controls() {
        boolean busy = call != null;
        if (model.isEmpty()) {
            modelLabel.setText("انتخاب مدل");
        } else {
            String kind = GapApi.kind(model);
            modelLabel.setText(kind.equals("text") ? model : model + "  ·  " + (kind.equals("image") ? "تصویر" : "گفتار"));
        }
        attachButton.setEnabled(!busy && GapApi.usesAttachments(model));
        attachButton.setAlpha(attachButton.isEnabled() ? 1f : .4f);
        if (webSearchButton != null) {
            webSearchButton.setEnabled(!busy && GapApi.usesAttachments(model) && plans.hasFeature(Plans.FEAT_WEB));
            webSearchButton.setAlpha(webSearchButton.isEnabled() ? 1f : .45f);
        }
        boolean hasContent = !input.getText().toString().trim().isEmpty() || !attachments.isEmpty();
        sendButton.setEnabled(busy || (!busy && hasContent && !model.isEmpty()));
        sendButton.setAlpha(sendButton.isEnabled() ? 1f : .45f);
        if (planLabel != null) {
            planLabel.setText("طرح: " + plans.label());
        }
        double pctExact = plans.remainingPercentExact();
        if (creditPercentLabel != null) {
            String pctText;
            if (pctExact >= 99.95) pctText = "100%";
            else if (pctExact <= 0.05) pctText = "0%";
            else pctText = String.format(Locale.US, "%.1f%%", pctExact);
            creditPercentLabel.setText(String.format(Locale.US, "باقی‌مانده: $%.3f (%s)", plans.remainingUsd(), pctText));
            creditPercentLabel.setTextColor(pctExact < 5 ? 0xffdc2626 : pctExact < 20 ? 0xffd97706 : TEAL);
        }
        if (creditFill != null && creditEmpty != null) {
            float fillW = (float) Math.max(0.0, Math.min(100.0, pctExact));
            float emptyW = Math.max(0f, 100f - fillW);
            ((LinearLayout.LayoutParams) creditFill.getLayoutParams()).weight = fillW;
            ((LinearLayout.LayoutParams) creditEmpty.getLayoutParams()).weight = emptyW;
            creditFill.setVisibility(fillW <= 0.05f ? View.GONE : View.VISIBLE);
            creditEmpty.setVisibility(emptyW <= 0.05f ? View.GONE : View.VISIBLE);
            int barColor = pctExact < 5 ? 0xffdc2626 : pctExact < 20 ? 0xffd97706 : TEAL;
            creditFill.setBackground(fill(barColor, 6));
            creditFill.requestLayout();
            creditEmpty.requestLayout();
        }
        sendButton.setImageResource(busy ? R.drawable.ic_stop : R.drawable.ic_send);
        sendButton.setContentDescription(busy ? "توقف درخواست" : "ارسال پیام");
    }

    private void setStatus(String message) {
        setStatus(message, false);
    }

    private void setStatus(String message, boolean persistent) {
        uiHandler.removeCallbacks(clearStatusTask);
        uiHandler.removeCallbacks(tgPollLoop);
        status.setText(message == null ? "" : message);
        boolean visible = message != null && !message.isEmpty();
        status.setVisibility(visible ? View.VISIBLE : View.GONE);
        if (visible && !persistent) {
            uiHandler.postDelayed(clearStatusTask, 3500);
        }
    }

    private void newChat() {
        archive.saveDraft(chat, input.getText().toString());
        chat = 0;
        getSharedPreferences("interface", MODE_PRIVATE).edit().putLong("chat", 0).apply();
        input.setText(archive.draft(0));
        render(null, "");
        controls();
    }

    @Override protected void onSaveInstanceState(Bundle out) {
        super.onSaveInstanceState(out);
        out.putString("draft", input.getText().toString());
    }

    private final Runnable tgPollLoop = new Runnable() {
        @Override public void run() {
            if (isDestroyed()) return;
            pollTelegram();
            boolean awaiting = getSharedPreferences("licence", MODE_PRIVATE).getBoolean("awaiting_activation", false);
            uiHandler.postDelayed(this, awaiting ? 2500 : 5000);
        }
    };

    @Override protected void onResume() {
        super.onResume();
        uiHandler.removeCallbacks(tgPollLoop);
        uiHandler.post(tgPollLoop);
        controls();
    }

    @Override protected void onPause() {
        boolean awaiting = getSharedPreferences("licence", MODE_PRIVATE).getBoolean("awaiting_activation", false);
        if (!awaiting) {
            uiHandler.removeCallbacks(tgPollLoop);
        }
        super.onPause();
    }

    @Override protected void onStop() { super.onStop(); stopPlayer(); }

    @Override protected void onDestroy() {
        uiHandler.removeCallbacks(clearStatusTask);
        uiHandler.removeCallbacks(tgPollLoop);
        if (pending != null) pending.cancel(true);
        if (call != null) { GapApi.Call previous = call; call = null; new Thread(previous::cancel, "gapgpt-close").start(); }
        io.shutdownNow();
        tgIo.shutdownNow();
        stopPlayer();
        archive.close();
        super.onDestroy();
    }
}
