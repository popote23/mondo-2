package ma.mondotv.app;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.view.Gravity;
import android.view.KeyEvent;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.AdapterView;
import android.widget.ArrayAdapter;
import android.widget.BaseAdapter;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import androidx.media3.common.MediaItem;
import androidx.media3.common.PlaybackException;
import androidx.media3.common.Player;
import androidx.media3.datasource.DefaultHttpDataSource;
import androidx.media3.exoplayer.ExoPlayer;
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory;
import androidx.media3.ui.PlayerView;

import com.bumptech.glide.Glide;

import java.io.BufferedReader;
import java.io.BufferedWriter;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStreamWriter;
import java.net.HttpURLConnection;
import java.net.URL;
import java.text.SimpleDateFormat;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Date;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.regex.Matcher;
import java.util.regex.Pattern;


public class MainActivity extends Activity {
    static final String UA = "Mozilla/5.0 (Linux; Android 9) AppleWebKit/537.36 Chrome/110 Mobile Safari/537.36";
    static final String[] CATS = {"Toutes catégories", "Actualités", "Général", "Films", "Séries", "Musique", "Sport", "Enfants", "Documentaires", "Religion", "Divertissement", "Autres"};
    static final Pattern ATTR = Pattern.compile("([\\w-]+)=\"([^\"]*)\"");
    static final Pattern RES = Pattern.compile("\\((\\d{3,4})[pi]\\)");
    static final Pattern ADULT = Pattern.compile("(?i)\\b(xxx|porn|adult|erotic|playboy)\\b");

    static class Src { String url, ref, ua; int q; }

    static class Ch {
        String name, logo, cc, b;
        int q, ci;
        boolean ar, fr, pub;
        List<Src> s = new ArrayList<>();
        String key() { return cc + "|" + name; }
        @Override public boolean equals(Object o) { return o instanceof Ch && ((Ch) o).key().equals(key()); }
        @Override public int hashCode() { return key().hashCode(); }
    }

    final List<Ch> all = new ArrayList<>(), shown = new ArrayList<>();
    List<Ch> zl = new ArrayList<>();
    final List<String> keys = new ArrayList<>(), labels = new ArrayList<>();
    Map<String, List<Ch>> data = new LinkedHashMap<>(); // touché uniquement par le thread de mise à jour
    Set<String> favs = new HashSet<>();
    final Handler ui = new Handler(Looper.getMainLooper());
    final ExecutorService pool = Executors.newFixedThreadPool(12);
    volatile boolean dead, busy;
    SharedPreferences sp;
    SimpleDateFormat df;
    String sec = "A:0", query = "", numBuf = "";
    int cat, si, mode = 1; // mode 0 = plein écran, 1 = liste
    long lastBack;
    boolean playing;
    Ch pc, prev;

    FrameLayout root, holder, full;
    LinearLayout listScreen, banner;
    ListView secLv, chLv;
    ArrayAdapter<String> secAd;
    BaseAdapter chAd;
    TextView tvInfo, clk, listTitle, iName, iSub, iExtra, bNum, bName, bSub, bClock, numTv;
    ImageView bLogo;
    PlayerView pv;
    ExoPlayer player;

    final Runnable hideBanner = new Runnable() { public void run() { banner.setVisibility(View.GONE); } };
    final Runnable tick = new Runnable() {
        public void run() {
            String s = df.format(new Date());
            clk.setText(s); bClock.setText(s);
            ui.postDelayed(this, 20000);
        }
    };
    final Runnable goNum = new Runnable() {
        public void run() {
            numTv.setVisibility(View.GONE);
            if (numBuf.isEmpty()) return;
            int n = 0;
            try { n = Integer.parseInt(numBuf); } catch (Exception e) { }
            numBuf = "";
            if (n >= 1 && n <= zl.size()) { play(zl.get(n - 1)); showBanner(); }
            else toast("Chaîne " + n + " introuvable");
        }
    };

    int dp(int v) { return (int) (v * getResources().getDisplayMetrics().density + .5f); }

    TextView tv(float size, int color, boolean bold) {
        TextView t = new TextView(this);
        t.setTextSize(size); t.setTextColor(color);
        if (bold) t.setTypeface(Typeface.DEFAULT_BOLD);
        return t;
    }

    @Override protected void onCreate(Bundle b) {
        super.onCreate(b);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        sp = getSharedPreferences("p", MODE_PRIVATE);
        favs = new HashSet<>(sp.getStringSet("fav", new HashSet<String>()));
        sec = sp.getString("sec", "A:0");
        df = new SimpleDateFormat("EEE d MMM  HH:mm", Locale.FRENCH);

        player = new ExoPlayer.Builder(this).build();
        player.addListener(new Player.Listener() {
            @Override public void onPlayerError(PlaybackException e) {
                if (!playing || pc == null) return;
                if (e.errorCode == PlaybackException.ERROR_CODE_BEHIND_LIVE_WINDOW) {
                    player.seekToDefaultPosition(); player.prepare(); return;
                }
                si++; start(); // bascule automatique vers le flux alternatif
            }
        });

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);
        buildList();
        buildFull();
        root.addView(listScreen);
        root.addView(full);
        full.setVisibility(View.GONE);

        pv = new PlayerView(this);
        pv.setPlayer(player);
        pv.setShowBuffering(PlayerView.SHOW_BUFFERING_ALWAYS);
        pv.setBackgroundColor(Color.BLACK);
        pv.setUseController(false);
        pv.setOnClickListener(v -> {
            if (mode == 0 && pc != null) showList();
            else if (mode == 1 && playing) goFull();
        });
        pv.setFocusable(false);
        holder.addView(pv, new FrameLayout.LayoutParams(-1, -1));
        setContentView(root);

        tick.run();
        rebuild();
        startData(false);
    }

    // ---------- Construction de l'interface "récepteur" ----------
    LinearLayout panel() {
        LinearLayout p = new LinearLayout(this);
        p.setOrientation(LinearLayout.VERTICAL);
        GradientDrawable g = new GradientDrawable();
        g.setColor(0x55000000); g.setCornerRadius(dp(10));
        p.setBackground(g);
        p.setPadding(dp(6), dp(6), dp(6), dp(6));
        return p;
    }

    void styleLv(ListView lv) {
        GradientDrawable g = new GradientDrawable();
        g.setColor(0xCC1E88E5); g.setCornerRadius(dp(6));
        lv.setSelector(g);
        lv.setDrawSelectorOnTop(true);
        lv.setDivider(new ColorDrawable(0x18FFFFFF));
        lv.setDividerHeight(1);
    }

    TextView legend(int bg, int fg, String txt, final Runnable r) {
        TextView t = tv(13, fg, true);
        t.setText(txt);
        t.setBackgroundColor(bg);
        t.setPadding(dp(12), dp(5), dp(12), dp(5));
        t.setOnClickListener(v -> r.run());
        t.setFocusable(false);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(-2, -2);
        lp.setMargins(dp(4), 0, dp(4), 0);
        t.setLayoutParams(lp);
        return t;
    }

    void buildList() {
        listScreen = new LinearLayout(this);
        listScreen.setOrientation(LinearLayout.VERTICAL);
        listScreen.setBackground(new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, new int[]{0xFF14397A, 0xFF050B1A}));

        LinearLayout top = new LinearLayout(this);
        top.setGravity(Gravity.CENTER_VERTICAL);
        top.setPadding(dp(20), dp(10), dp(20), dp(4));
        TextView logo = tv(24, 0xFFFFC107, true); logo.setText("MondoTV");
        tvInfo = tv(13, 0xFFB0BEC5, false); tvInfo.setGravity(Gravity.CENTER); tvInfo.setSingleLine(true);
        clk = tv(16, Color.WHITE, true);
        top.addView(logo);
        top.addView(tvInfo, new LinearLayout.LayoutParams(0, -2, 1));
        top.addView(clk);
        listScreen.addView(top);

        LinearLayout body = new LinearLayout(this);
        body.setPadding(dp(10), 0, dp(10), 0);

        LinearLayout left = panel();
        TextView h1 = tv(12, 0xFF90CAF9, true); h1.setText("GROUPES"); h1.setPadding(dp(8), dp(2), 0, dp(4));
        left.addView(h1);
        secAd = new ArrayAdapter<String>(this, android.R.layout.simple_list_item_1, labels) {
            @Override public View getView(int i, View v, ViewGroup p) {
                TextView t = (TextView) super.getView(i, v, p);
                t.setTextSize(16);
                String k = keys.get(i);
                t.setTextColor(k.equals(sec) ? 0xFFFFC107 : k.startsWith("A:") ? 0xFFA5D6A7 : k.startsWith("F:") ? 0xFF90CAF9 : Color.WHITE);
                return t;
            }
        };
        secLv = new ListView(this); secLv.setAdapter(secAd); styleLv(secLv);
        secLv.setOnItemClickListener((p, v, i, id) -> pickSec(keys.get(i), true));
        left.addView(secLv, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout mid = panel();
        listTitle = tv(12, 0xFF90CAF9, true); listTitle.setPadding(dp(8), dp(2), 0, dp(4)); listTitle.setSingleLine(true);
        mid.addView(listTitle);
        chAd = new BaseAdapter() {
            public int getCount() { return shown.size(); }
            public Object getItem(int i) { return shown.get(i); }
            public long getItemId(int i) { return i; }
            public View getView(int i, View v, ViewGroup p) {
                if (v == null) v = row();
                Ch c = shown.get(i);
                ((TextView) v.findViewById(1)).setText(String.format(Locale.ROOT, "%03d", i + 1));
                ImageView iv = (ImageView) v.findViewById(2);
                if (c.logo != null && c.logo.startsWith("http")) Glide.with(MainActivity.this).load(c.logo).into(iv);
                else Glide.with(MainActivity.this).clear(iv);
                ((TextView) v.findViewById(3)).setText(c.name);
                ((TextView) v.findViewById(4)).setText((c.equals(pc) && playing ? "► " : "") + (favs.contains(c.key()) ? "★ " : "") + c.cc + " " + qlab(c.q));
                return v;
            }
        };
        chLv = new ListView(this); chLv.setAdapter(chAd); styleLv(chLv);
        chLv.setOnItemClickListener((p, v, i, id) -> {
            Ch c = shown.get(i);
            if (playing && c.equals(pc)) goFull(); // 2e appui sur OK : plein écran
            else play(c);                                // 1er appui : aperçu
        });
        chLv.setOnItemSelectedListener(new AdapterView.OnItemSelectedListener() {
            public void onItemSelected(AdapterView<?> p, View v, int i, long id) { if (i >= 0 && i < shown.size()) info(shown.get(i)); }
            public void onNothingSelected(AdapterView<?> p) {}
        });
        mid.addView(chLv, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout right = panel();
        holder = new FrameLayout(this);
        holder.setBackgroundColor(Color.BLACK);
        holder.addOnLayoutChangeListener((v, l, t, r, bt, ol, ot, oR, ob) -> {
            int h = (r - l) * 9 / 16;
            if (h > 0 && Math.abs(bt - t - h) > 2) { ViewGroup.LayoutParams lp = v.getLayoutParams(); lp.height = h; v.setLayoutParams(lp); }
        });
        right.addView(holder, new LinearLayout.LayoutParams(-1, dp(180)));
        iName = tv(20, Color.WHITE, true); iName.setPadding(dp(4), dp(10), dp(4), 0); iName.setMaxLines(2);
        iSub = tv(14, 0xFFB0BEC5, false); iSub.setPadding(dp(4), dp(4), dp(4), 0);
        iExtra = tv(14, 0xFFFFC107, false); iExtra.setPadding(dp(4), dp(4), dp(4), 0);
        right.addView(iName); right.addView(iSub); right.addView(iExtra);

        LinearLayout.LayoutParams l1 = new LinearLayout.LayoutParams(0, -1, 29), l2 = new LinearLayout.LayoutParams(0, -1, 40), l3 = new LinearLayout.LayoutParams(0, -1, 31);
        l1.setMargins(dp(4), dp(4), dp(4), dp(4)); l2.setMargins(dp(4), dp(4), dp(4), dp(4)); l3.setMargins(dp(4), dp(4), dp(4), dp(4));
        body.addView(left, l1); body.addView(mid, l2); body.addView(right, l3);
        listScreen.addView(body, new LinearLayout.LayoutParams(-1, 0, 1));

        LinearLayout leg = new LinearLayout(this);
        leg.setGravity(Gravity.CENTER_VERTICAL);
        leg.setPadding(dp(14), dp(6), dp(14), dp(10));
        leg.addView(legend(0xFFD32F2F, Color.WHITE, "ROUGE  Favori", () -> toggleFav(highlighted())));
        leg.addView(legend(0xFF388E3C, Color.WHITE, "VERT  Catégorie", () -> cycleCat()));
        leg.addView(legend(0xFFFBC02D, Color.BLACK, "JAUNE  Mise à jour", () -> startData(true)));
        leg.addView(legend(0xFF1976D2, Color.WHITE, "BLEU  Recherche", () -> askSearch()));
        TextView hint = tv(12, 0xFF90A4AE, false);
        hint.setText("   OK : aperçu / plein écran    RETOUR : plein écran");
        leg.addView(hint);
        listScreen.addView(leg);
    }

    View row() {
        LinearLayout r = new LinearLayout(this);
        r.setGravity(Gravity.CENTER_VERTICAL);
        r.setPadding(dp(8), dp(6), dp(8), dp(6));
        TextView n = tv(15, 0xFF90CAF9, false); n.setId(1); n.setTypeface(Typeface.MONOSPACE);
        r.addView(n, new LinearLayout.LayoutParams(dp(46), -2));
        ImageView iv = new ImageView(this); iv.setId(2); iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(dp(52), dp(32)); lp.setMargins(0, 0, dp(10), 0);
        r.addView(iv, lp);
        TextView t = tv(17, Color.WHITE, false); t.setId(3); t.setSingleLine(true); t.setEllipsize(android.text.TextUtils.TruncateAt.END);
        r.addView(t, new LinearLayout.LayoutParams(0, -2, 1));
        TextView q = tv(13, 0xFFFFC107, true); q.setId(4); q.setSingleLine(true);
        r.addView(q);
        return r;
    }

    void buildFull() {
        full = new FrameLayout(this);
        banner = new LinearLayout(this);
        banner.setGravity(Gravity.CENTER_VERTICAL);
        banner.setPadding(dp(24), dp(12), dp(24), dp(16));
        banner.setBackgroundColor(0xE60A1A3A);
        banner.setVisibility(View.GONE);
        bNum = tv(34, 0xFFFFC107, true); bNum.setMinWidth(dp(100));
        bLogo = new ImageView(this); bLogo.setScaleType(ImageView.ScaleType.FIT_CENTER);
        LinearLayout tx = new LinearLayout(this);
        tx.setOrientation(LinearLayout.VERTICAL); tx.setPadding(dp(16), 0, dp(16), 0);
        bName = tv(26, Color.WHITE, true); bName.setSingleLine(true);
        bSub = tv(15, 0xFFB0BEC5, false); bSub.setSingleLine(true);
        tx.addView(bName); tx.addView(bSub);
        bClock = tv(16, Color.WHITE, true);
        banner.addView(bNum);
        banner.addView(bLogo, new LinearLayout.LayoutParams(dp(80), dp(48)));
        banner.addView(tx, new LinearLayout.LayoutParams(0, -2, 1));
        banner.addView(bClock);
        full.addView(banner, new FrameLayout.LayoutParams(-1, -2, Gravity.BOTTOM));
        numTv = tv(54, Color.WHITE, true);
        numTv.setBackgroundColor(0xAA000000); numTv.setPadding(dp(20), dp(8), dp(20), dp(8)); numTv.setVisibility(View.GONE);
        full.addView(numTv, new FrameLayout.LayoutParams(-2, -2, Gravity.TOP | Gravity.END));
    }

    // ---------- Navigation entre écrans ----------
    void attach(ViewGroup to) {
        ViewGroup p = (ViewGroup) pv.getParent();
        if (p == to) return;
        if (p != null) p.removeView(pv);
        to.addView(pv, 0, new FrameLayout.LayoutParams(-1, -1));
    }

    void showList() {
        mode = 1;
        full.setVisibility(View.GONE);
        listScreen.setVisibility(View.VISIBLE);
        attach(holder);
        pv.setUseController(false); pv.setFocusable(false);
        banner.setVisibility(View.GONE);
        chLv.requestFocus();
        int i = pc == null ? -1 : shown.indexOf(pc);
        if (i >= 0) chLv.setSelection(i);
        if (pc != null) info(pc);
        secAd.notifyDataSetChanged();
    }

    void goFull() {
        if (pc == null) return;
        mode = 0;
        if (shown.contains(pc) || !zl.contains(pc)) zl = new ArrayList<>(shown);
        listScreen.setVisibility(View.GONE);
        full.setVisibility(View.VISIBLE);
        attach(full);
        pv.setUseController(false); pv.setFocusable(false);
        showBanner();
    }

    void showBanner() {
        if (pc == null) return;
        int n = zl.indexOf(pc) + 1;
        bNum.setText(n > 0 ? String.format(Locale.ROOT, "%03d", n) : "---");
        bName.setText(pc.name);
        bSub.setText(where(pc) + (pc.q > 0 ? " • " + qlab(pc.q) : "") + (pc.s.size() > 1 ? " • flux " + (si + 1) + "/" + pc.s.size() : ""));
        if (pc.logo != null && pc.logo.startsWith("http")) Glide.with(this).load(pc.logo).into(bLogo); else Glide.with(this).clear(bLogo);
        banner.setVisibility(View.VISIBLE);
        ui.removeCallbacks(hideBanner); ui.postDelayed(hideBanner, 4000);
    }

    void info(Ch c) {
        iName.setText(c.name);
        iSub.setText(where(c));
        iExtra.setText((c.q > 0 ? qlab(c.q) + " " + c.q + "p • " : "") + c.s.size() + " flux" + (favs.contains(c.key()) ? " • ★ Favori" : ""));
    }

    static String qlab(int q) { return q >= 1080 ? "FHD" : q >= 720 ? "HD" : q > 0 ? "SD" : ""; }

    Ch highlighted() {
        int i = chLv.getSelectedItemPosition();
        return (mode == 1 && i >= 0 && i < shown.size()) ? shown.get(i) : pc;
    }

    // ---------- Groupes, liste, favoris ----------
    static final List<String> ARABORDER = Arrays.asList("MA", "DZ", "TN", "LY", "MR", "EG", "SA", "AE", "QA", "KW", "BH", "OM", "IQ", "SY", "LB", "JO", "PS", "YE", "SD", "SO", "DJ", "KM");
    static final Set<String> ARABCC = new HashSet<>(ARABORDER);

    static int cp(String cc) { int i = ARABORDER.indexOf(cc); return i < 0 ? 50 : i; }

    static boolean hasAr(String s) {
        for (int i = 0; i < s.length(); i++) { char ch = s.charAt(i); if (ch >= 0x0600 && ch <= 0x06FF) return true; }
        return false;
    }

    String where(Ch c) {
        return (c.ar ? "Arabe • " : "Français • ") + nm(c.cc) + " • " + CATS[c.ci];
    }

    // Groupes : Favoris > ARABE (par type) > FRANÇAIS (par type)
    void rebuild() {
        int[] ca = new int[CATS.length], cf = new int[CATS.length];
        for (Ch c : all) {
            if (c.ar) { ca[0]++; ca[c.ci]++; }
            else if (c.fr) { cf[0]++; cf[c.ci]++; }
        }
        keys.clear(); labels.clear();
        keys.add("FAV"); labels.add("★ Favoris (" + favs.size() + ")");
        for (int n = 0; n < CATS.length; n++) if (ca[n] > 0) { keys.add("A:" + n); labels.add("ARABE • " + (n == 0 ? "Toutes" : CATS[n]) + " (" + ca[n] + ")"); }
        for (int n = 0; n < CATS.length; n++) if (cf[n] > 0) { keys.add("F:" + n); labels.add("FRANÇAIS • " + (n == 0 ? "Toutes" : CATS[n]) + " (" + cf[n] + ")"); }
        secAd.notifyDataSetChanged();
    }

    void pickSec(String k, boolean focus) {
        sec = k; query = ""; cat = 0;
        refresh();
        secAd.notifyDataSetChanged();
        if (focus) chLv.requestFocus();
    }

    void cycleCat() {
        boolean typed = (sec.startsWith("A:") || sec.startsWith("F:")) && !sec.endsWith(":0");
        if (sec.equals("FAV") || typed) { toast("Filtre indisponible dans ce groupe"); return; }
        cat = (cat + 1) % CATS.length;
        refresh();
    }

    void refresh() {
        shown.clear();
        boolean ta = sec.startsWith("A:"), tf = sec.startsWith("F:");
        int tn = 0;
        if (ta || tf) { try { tn = Integer.parseInt(sec.substring(2)); } catch (Exception e) { } }
        String q = query.toLowerCase(Locale.ROOT);
        for (Ch c : all) {
            if (!q.isEmpty()) { if (!c.name.toLowerCase(Locale.ROOT).contains(q)) continue; }
            else if (sec.equals("FAV")) { if (!favs.contains(c.key())) continue; }
            else if (ta) { if (!c.ar || (tn > 0 && c.ci != tn)) continue; }
            else if (tf) { if (c.ar || !c.fr || (tn > 0 && c.ci != tn)) continue; }
            else continue;
            if (cat > 0 && c.ci != cat) continue;
            shown.add(c);
        }
        Collections.sort(shown, (a, b) -> a.ci != b.ci ? a.ci - b.ci : (cp(a.cc) != cp(b.cc) ? cp(a.cc) - cp(b.cc) : (a.q != b.q ? b.q - a.q : a.name.compareToIgnoreCase(b.name))));
        String g;
        if (!query.isEmpty()) g = "Recherche : " + query;
        else { int i = keys.indexOf(sec); g = i >= 0 ? labels.get(i).replaceAll("\\s*\\(\\d+\\)$", "") : sec; }
        listTitle.setText(g + (cat > 0 ? "  •  " + CATS[cat] : "") + "  (" + shown.size() + ")");
        chAd.notifyDataSetChanged();
    }

    void toggleFav(Ch c) {
        if (c == null) return;
        Set<String> n = new HashSet<>(favs);
        String k = c.key();
        boolean add = n.add(k);
        if (!add) n.remove(k);
        favs = n;
        sp.edit().putStringSet("fav", n).apply();
        toast(add ? "★ Ajouté aux favoris" : "Retiré des favoris");
        rebuild();
        if (sec.equals("FAV")) refresh(); else chAd.notifyDataSetChanged();
        if (mode == 1) info(c);
    }

    void askSearch() {
        final EditText et = new EditText(this);
        et.setSingleLine(true); et.setText(query);
        new AlertDialog.Builder(this).setTitle("Rechercher une chaîne").setView(et)
                .setPositiveButton("OK", (d, w) -> { query = et.getText().toString().trim(); if (mode == 0) showList(); refresh(); })
                .setNegativeButton("Annuler", null).show();
    }

    String nm(String cc) {
        if (cc.equals("INT")) return "International";
        return new Locale("", cc.equals("UK") ? "GB" : cc).getDisplayCountry(Locale.FRENCH);
    }

    static int ci(String g) {
        g = g == null ? "" : g.split(";")[0].trim().toLowerCase(Locale.ROOT);
        switch (g) {
            case "news": case "business": case "weather": case "legislative": return 1;
            case "general": case "public": case "classic": return 2;
            case "movies": return 3;
            case "series": return 4;
            case "music": return 5;
            case "sports": case "outdoor": return 6;
            case "kids": case "animation": return 7;
            case "documentary": case "science": case "culture": case "education": case "travel": return 8;
            case "religious": return 9;
            case "entertainment": case "comedy": case "lifestyle": case "family": case "relax": case "cooking": return 10;
            default: return 11;
        }
    }

    void say(final String s) { ui.post(() -> tvInfo.setText(s)); }

    // ---------- Données : cache instantané + mise à jour en arrière-plan ----------
    void startData(final boolean force) {
        if (busy) { toast("Mise à jour déjà en cours"); return; }
        busy = true;
        new Thread(() -> {
            try {
                if (data.isEmpty()) {
                    data = loadCache();
                    if (!data.isEmpty()) {
                        final List<Ch> l = new ArrayList<>();
                        for (List<Ch> li : data.values()) l.addAll(li);
                        ui.post(() -> { all.addAll(l); rebuild(); restoreLast(); });
                    }
                }
                long age = System.currentTimeMillis() - sp.getLong("t2", 0);
                if (!force && !data.isEmpty() && age < 6L * 3600 * 1000) { say("Chaînes prêtes • " + total() + " chaînes (mémorisées)"); return; }
                updateAll();
            } finally { busy = false; }
        }).start();
    }

    int total() { int n = 0; for (List<Ch> li : data.values()) n += li.size(); return n; }

    void restoreLast() {
        String lk = sp.getString("last", "");
        if (!keys.contains(sec)) sec = "A:0";
        if (!keys.contains(sec)) sec = keys.size() > 1 ? keys.get(1) : "FAV";
        refresh();
        Ch t = null;
        for (Ch c : shown) if (c.key().equals(lk)) { t = c; break; }
        if (t == null) for (Ch c : all) if (c.key().equals(lk)) { t = c; break; }
        if (t != null) { play(t); goFull(); } else showList();
    }

    String[] src(String kind, String code, String tag) {
        String base = "https://iptv-org.github.io/iptv/" + (kind.equals("c") ? "countries/" : kind.equals("l") ? "languages/" : "regions/") + code + ".m3u";
        String fb = kind.equals("c") ? "https://raw.githubusercontent.com/iptv-org/iptv/master/streams/" + code + ".m3u" : null;
        return new String[]{tag + ":" + kind + code, tag, kind.equals("c") ? code.toUpperCase(Locale.ROOT) : "", base, fb};
    }

    // Plan de recherche : le Maroc, puis TOUT l'arabe (langues + régions + pays arabes), puis le français
    List<String[]> plan() {
        List<String> langs = new ArrayList<>();
        String md = get("https://raw.githubusercontent.com/iptv-org/iptv/master/PLAYLISTS.md");
        if (md != null) {
            Matcher lm = Pattern.compile("<td align=\"left\">([^<]*)</td><td align=\"right\">\\d+</td><td align=\"left\" nowrap><code>[^<]*/languages/([a-z]+)\\.m3u").matcher(md);
            while (lm.find()) if (lm.group(1).toLowerCase(Locale.ROOT).contains("arab")) langs.add(lm.group(2));
        }
        for (String x : new String[]{"ara", "arz", "arb"}) if (!langs.contains(x)) langs.add(x);
        List<String[]> p = new ArrayList<>();
        p.add(src("c", "ma", "A"));
        for (String x : langs) p.add(src("l", x, "A"));
        for (String x : new String[]{"arab", "maghreb", "gcc"}) p.add(src("r", x, "A"));
        for (String x : ARABORDER) { String lx = x.toLowerCase(Locale.ROOT); if (!lx.equals("ma")) p.add(src("c", lx, "A")); }
        p.add(src("c", "int", "O")); p.add(src("c", "undefined", "O")); // on n'y garde que ce qui est arabe
        p.add(src("c", "fr", "F")); p.add(src("l", "fra", "F"));
        return p;
    }

    void updateAll() {
        List<String[]> plan = plan();
        Map<String, Ch> known = new HashMap<>();
        List<Ch> failed = new ArrayList<>();
        int idx = 0, got = 0;
        boolean savedA = false;
        for (final String[] s : plan) {
            if (dead) return;
            idx++;
            if (!savedA && !s[1].equals("A")) { savedA = true; saveCache(); }
            say("Mise à jour • " + (s[1].equals("F") ? "chaînes FRANÇAISES" : "chaînes ARABES") + " • " + idx + "/" + plan.size() + " • " + all.size() + " chaînes");
            String t = get(s[3]);
            if (t == null && s[4] != null) t = get(s[4]);
            if (t == null || !t.contains("#EXTINF")) continue;
            got++;
            List<Ch> cs = new ArrayList<>();
            for (Ch c : parse(t, s[1].charAt(0), s[2], s[0], known)) if (c.ar || c.fr) cs.add(c); // arabe et français uniquement
            List<Ch> bad = new ArrayList<>();
            final List<Ch> ok = verify(cs, false, bad);
            failed.addAll(bad);
            if (ok.isEmpty()) continue; // on garde l'ancienne liste si rien ne répond (réseau instable)
            data.put(s[0], ok);
            final String id = s[0];
            ui.post(() -> applyBatch(id, ok));
        }
        // 2e passe, plus patiente, sur les chaînes injoignables : on n'en perd aucune par simple lenteur
        if (!failed.isEmpty() && !dead) {
            say("Deuxième passe : " + failed.size() + " chaînes à revérifier…");
            List<Ch> back = verify(failed, true, new ArrayList<Ch>());
            Map<String, List<Ch>> by = new LinkedHashMap<>();
            for (Ch c : back) { List<Ch> li = by.get(c.b); if (li == null) { li = new ArrayList<>(); by.put(c.b, li); } li.add(c); }
            for (Map.Entry<String, List<Ch>> e : by.entrySet()) {
                final List<Ch> merged = new ArrayList<>();
                List<Ch> old = data.get(e.getKey());
                if (old != null) merged.addAll(old);
                merged.addAll(e.getValue());
                data.put(e.getKey(), merged);
                final String id = e.getKey();
                ui.post(() -> applyBatch(id, merged));
            }
        }
        if (got > 0) {
            sp.edit().putLong("t2", System.currentTimeMillis()).apply();
            saveCache();
            int ar = 0, fr = 0;
            for (List<Ch> li : data.values()) for (Ch c : li) { if (c.ar) ar++; else if (c.fr) fr++; }
            say("À jour • " + ar + " chaînes arabes • " + fr + " chaînes françaises");
        } else say("Hors ligne • chaînes mémorisées");
    }

    void applyBatch(String id, List<Ch> ok) {
        for (Iterator<Ch> it = all.iterator(); it.hasNext(); ) if (id.equals(it.next().b)) it.remove();
        all.addAll(ok);
        rebuild();
        refresh();
    }

    void saveCache() {
        try {
            File tmp = new File(getFilesDir(), "cache2.tmp");
            BufferedWriter w = new BufferedWriter(new OutputStreamWriter(new FileOutputStream(tmp), "UTF-8"));
            for (List<Ch> li : data.values()) for (Ch c : li) {
                w.write("C\t" + c.b + "\t" + c.cc + "\t" + c.ci + "\t" + c.q + "\t" + (c.ar ? "A" : c.fr ? "F" : "O") + "\t" + c.name + "\t" + (c.logo == null ? "" : c.logo) + "\n");
                for (Src s : c.s) w.write("S\t" + s.q + "\t" + s.url + "\t" + (s.ref == null ? "" : s.ref) + "\t" + (s.ua == null ? "" : s.ua) + "\n");
            }
            w.close();
            tmp.renameTo(new File(getFilesDir(), "cache2.txt"));
        } catch (Exception e) { }
    }

    Map<String, List<Ch>> loadCache() {
        Map<String, List<Ch>> m = new LinkedHashMap<>();
        try {
            BufferedReader r = new BufferedReader(new InputStreamReader(new FileInputStream(new File(getFilesDir(), "cache2.txt")), "UTF-8"));
            String l; Ch c = null;
            while ((l = r.readLine()) != null) {
                String[] p = l.split("\t", -1);
                if (p[0].equals("C") && p.length >= 8) {
                    if (p[5].equals("O")) { c = null; continue; }
                    c = new Ch(); c.b = p[1]; c.cc = p[2]; c.ci = Integer.parseInt(p[3]); c.q = Integer.parseInt(p[4]);
                    c.ar = p[5].equals("A"); c.fr = p[5].equals("F"); c.pub = true; c.name = p[6]; c.logo = p[7].isEmpty() ? null : p[7];
                    List<Ch> li = m.get(c.b);
                    if (li == null) { li = new ArrayList<>(); m.put(c.b, li); }
                    li.add(c);
                } else if (p[0].equals("S") && c != null && p.length >= 5) {
                    Src s = new Src(); s.q = Integer.parseInt(p[1]); s.url = p[2]; s.ref = p[3].isEmpty() ? null : p[3]; s.ua = p[4].isEmpty() ? null : p[4];
                    c.s.add(s);
                }
            }
            r.close();
        } catch (Exception e) { }
        return m;
    }

    List<Ch> parse(String txt, char tag, String bcc, String bid, Map<String, Ch> known) {
        List<Ch> batch = new ArrayList<>();
        String inf = null, ref = null, ua = null;
        for (String l : txt.split("\n")) {
            l = l.trim();
            if (l.startsWith("#EXTINF")) { inf = l; ref = null; ua = null; }
            else if (l.startsWith("#EXTVLCOPT:http-referrer=")) ref = l.substring(l.indexOf('=') + 1);
            else if (l.startsWith("#EXTVLCOPT:http-user-agent=")) ua = l.substring(l.indexOf('=') + 1);
            else if (!l.isEmpty() && !l.startsWith("#") && inf != null) {
                if (l.startsWith("http")) {
                    Map<String, String> at = new HashMap<>();
                    Matcher mt = ATTR.matcher(inf);
                    while (mt.find()) at.put(mt.group(1), mt.group(2));
                    String title = inf.substring(inf.lastIndexOf(',') + 1).trim();
                    String grp = at.get("group-title"); if (grp == null) grp = "";
                    if (!ADULT.matcher(title + " " + grp).find()) {
                        Matcher rm = RES.matcher(title);
                        int q = rm.find() ? Integer.parseInt(rm.group(1)) : 0;
                        String name = title.replaceAll("\\s*\\(\\d{3,4}[pi]\\)", "").replaceAll("\\s*\\[[^\\]]*\\]", "").replaceAll("[\\t\\r\\n]", " ").trim();
                        if (!name.isEmpty()) {
                            String cc = bcc, id = at.get("tvg-id");
                            if (id != null) {
                                int d = id.lastIndexOf('.');
                                if (d >= 0) {
                                    String suf = id.substring(d + 1);
                                    int at2 = suf.indexOf('@');
                                    if (at2 >= 0) suf = suf.substring(0, at2);
                                    if (suf.length() >= 2 && suf.length() <= 3) cc = suf.toUpperCase(Locale.ROOT);
                                }
                            }
                            if (cc.isEmpty()) cc = "INT";
                            String key = cc + "|" + name.toLowerCase(Locale.ROOT);
                            Ch c = known.get(key);
                            if (c == null) {
                                c = new Ch(); c.name = name; c.logo = at.get("tvg-logo"); c.ci = ci(grp); c.cc = cc; c.b = bid;
                                c.ar = tag == 'A' || ARABCC.contains(cc) || hasAr(name);
                                c.fr = !c.ar && tag == 'F';
                                known.put(key, c); batch.add(c);
                            }
                            if (!c.pub) {
                                c.q = Math.max(c.q, q);
                                boolean dup = false;
                                for (Src o : c.s) if (o.url.equals(l)) { dup = true; break; }
                                if (!dup) { Src s = new Src(); s.url = l; s.ref = ref; s.ua = ua; s.q = q; c.s.add(s); }
                            }
                        }
                    }
                }
                inf = null;
            }
        }
        for (Ch c : batch) Collections.sort(c.s, (a, b) -> b.q - a.q);
        return batch;
    }

    // Teste les flux en parallèle ; "slow" = 2e passe avec délais plus longs
    List<Ch> verify(List<Ch> in, final boolean slow, List<Ch> bad) {
        List<Callable<Ch>> jobs = new ArrayList<>();
        for (final Ch c : in) jobs.add(() -> {
            List<Src> ok = new ArrayList<>();
            for (Src s : c.s) {
                if (dead) break;
                if (alive(s, slow ? 10000 : 5000, slow ? 12000 : 6000)) ok.add(s);
                if (ok.size() >= 3) break;
            }
            if (ok.isEmpty()) return null;
            c.s = ok; c.pub = true;
            return c;
        });
        List<Ch> out = new ArrayList<>();
        try {
            List<Future<Ch>> fs = pool.invokeAll(jobs);
            for (int i = 0; i < fs.size(); i++) {
                Ch r = null;
                try { r = fs.get(i).get(); } catch (Exception e) { }
                if (r != null) out.add(r); else bad.add(in.get(i));
            }
        } catch (Exception e) { }
        return out;
    }

    boolean alive(Src s, int ct, int rt) {
        String u = s.url;
        try {
            for (int hop = 0; hop < 4; hop++) {
                HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
                c.setConnectTimeout(ct); c.setReadTimeout(rt); c.setInstanceFollowRedirects(false);
                c.setRequestProperty("User-Agent", s.ua != null ? s.ua : UA);
                if (s.ref != null) c.setRequestProperty("Referer", s.ref);
                int code = c.getResponseCode();
                if (code >= 300 && code < 400) {
                    String l = c.getHeaderField("Location"); c.disconnect();
                    if (l == null) return false;
                    u = new URL(new URL(u), l).toString();
                    continue;
                }
                if (code != 200) { c.disconnect(); return false; }
                String ctp = c.getContentType();
                InputStream in = c.getInputStream();
                byte[] bf = new byte[1024];
                int n = in.read(bf);
                in.close(); c.disconnect();
                if (n <= 0) return false;
                String h = new String(bf, 0, n, "UTF-8");
                if (u.contains(".m3u8") || h.startsWith("#EXTM3U")) return h.contains("#EXTM3U");
                return ctp == null || !ctp.toLowerCase(Locale.ROOT).contains("text/html");
            }
        } catch (Exception e) { }
        return false;
    }

    String get(String u) {
        try {
            HttpURLConnection c = (HttpURLConnection) new URL(u).openConnection();
            c.setConnectTimeout(8000); c.setReadTimeout(20000);
            c.setRequestProperty("User-Agent", UA);
            if (c.getResponseCode() != 200) return null;
            BufferedReader r = new BufferedReader(new InputStreamReader(c.getInputStream(), "UTF-8"));
            StringBuilder sb = new StringBuilder();
            String l;
            while ((l = r.readLine()) != null) sb.append(l).append('\n');
            r.close();
            return sb.toString();
        } catch (Exception e) { return null; }
    }

    // ---------- Lecture ----------
    void play(Ch c) {
        if (pc != null && !c.equals(pc)) prev = pc;
        pc = c; si = 0; playing = true;
        sp.edit().putString("last", c.key()).putString("sec", sec).apply();
        start();
        info(c);
        chAd.notifyDataSetChanged();
    }

    void start() {
        if (pc == null) return;
        if (si >= pc.s.size()) { toast("Flux indisponible : " + pc.name); return; }
        Src s = pc.s.get(si);
        DefaultHttpDataSource.Factory f = new DefaultHttpDataSource.Factory()
                .setAllowCrossProtocolRedirects(true).setUserAgent(s.ua != null ? s.ua : UA);
        if (s.ref != null) { Map<String, String> h = new HashMap<>(); h.put("Referer", s.ref); f.setDefaultRequestProperties(h); }
        player.setMediaSource(new DefaultMediaSourceFactory(f).createMediaSource(MediaItem.fromUri(s.url)));
        player.prepare();
        player.setPlayWhenReady(true);
    }

    void zap(int d) {
        if (zl.isEmpty()) return;
        int n = zl.indexOf(pc) + d;
        if (n < 0) n = zl.size() - 1;
        if (n >= zl.size()) n = 0;
        play(zl.get(n));
        showBanner();
    }

    void vol(int d) {
        AudioManager am = (AudioManager) getSystemService(AUDIO_SERVICE);
        am.adjustStreamVolume(AudioManager.STREAM_MUSIC, d > 0 ? AudioManager.ADJUST_RAISE : AudioManager.ADJUST_LOWER, AudioManager.FLAG_SHOW_UI);
    }

    void digit(int d) {
        if (numBuf.length() >= 4) numBuf = "";
        numBuf += d;
        numTv.setText(numBuf); numTv.setVisibility(View.VISIBLE);
        ui.removeCallbacks(goNum); ui.postDelayed(goNum, 2000);
    }

    void toast(String s) { Toast.makeText(this, s, Toast.LENGTH_SHORT).show(); }

    // ---------- Télécommande ----------
    static boolean isFullKey(int k) {
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_DPAD_LEFT: case KeyEvent.KEYCODE_DPAD_RIGHT:
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
            case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_CHANNEL_DOWN: case KeyEvent.KEYCODE_PAGE_UP: case KeyEvent.KEYCODE_PAGE_DOWN:
            case KeyEvent.KEYCODE_MENU: case KeyEvent.KEYCODE_GUIDE: case KeyEvent.KEYCODE_TV: case KeyEvent.KEYCODE_INFO: case KeyEvent.KEYCODE_LAST_CHANNEL:
                return true;
            default:
                return k >= KeyEvent.KEYCODE_0 && k <= KeyEvent.KEYCODE_9;
        }
    }

    void onFull(int k) {
        switch (k) {
            case KeyEvent.KEYCODE_DPAD_UP: case KeyEvent.KEYCODE_CHANNEL_UP: case KeyEvent.KEYCODE_PAGE_UP: zap(1); break;
            case KeyEvent.KEYCODE_DPAD_DOWN: case KeyEvent.KEYCODE_CHANNEL_DOWN: case KeyEvent.KEYCODE_PAGE_DOWN: zap(-1); break;
            case KeyEvent.KEYCODE_DPAD_LEFT: vol(-1); break;
            case KeyEvent.KEYCODE_DPAD_RIGHT: vol(1); break;
            case KeyEvent.KEYCODE_DPAD_CENTER: case KeyEvent.KEYCODE_ENTER: case KeyEvent.KEYCODE_NUMPAD_ENTER:
                if (!numBuf.isEmpty()) { ui.removeCallbacks(goNum); goNum.run(); } else showList();
                break;
            case KeyEvent.KEYCODE_MENU: case KeyEvent.KEYCODE_GUIDE: case KeyEvent.KEYCODE_TV: showList(); break;
            case KeyEvent.KEYCODE_INFO: showBanner(); break;
            case KeyEvent.KEYCODE_LAST_CHANNEL: if (prev != null) { play(prev); showBanner(); } break;
            default: digit(k - KeyEvent.KEYCODE_0);
        }
    }

    @Override public boolean dispatchKeyEvent(KeyEvent e) {
        int k = e.getKeyCode();
        boolean down = e.getAction() == KeyEvent.ACTION_DOWN;
        if (k == KeyEvent.KEYCODE_PROG_RED || k == KeyEvent.KEYCODE_PROG_GREEN || k == KeyEvent.KEYCODE_PROG_YELLOW || k == KeyEvent.KEYCODE_PROG_BLUE) {
            if (down && e.getRepeatCount() == 0) {
                if (k == KeyEvent.KEYCODE_PROG_RED) toggleFav(highlighted());
                else if (k == KeyEvent.KEYCODE_PROG_GREEN) { if (mode == 0) showList(); else cycleCat(); }
                else if (k == KeyEvent.KEYCODE_PROG_YELLOW) startData(true);
                else askSearch();
            }
            return true;
        }
        if (mode == 0 && playing && pc != null && isFullKey(k)) {
            boolean volKey = k == KeyEvent.KEYCODE_DPAD_LEFT || k == KeyEvent.KEYCODE_DPAD_RIGHT;
            if (down && (e.getRepeatCount() == 0 || volKey)) onFull(k);
            return true;
        }
        if (mode == 1 && down) {
            View f = getCurrentFocus();
            if (k == KeyEvent.KEYCODE_DPAD_RIGHT && f == secLv) {
                int i = secLv.getSelectedItemPosition();
                if (i >= 0 && i < keys.size()) pickSec(keys.get(i), true);
                return true;
            }
            if (k == KeyEvent.KEYCODE_DPAD_LEFT && f == chLv) {
                secLv.requestFocus();
                int i = keys.indexOf(sec);
                if (i >= 0) secLv.setSelection(i);
                return true;
            }
        }
        return super.dispatchKeyEvent(e);
    }

    @Override public void onBackPressed() {
        if (mode == 1 && playing) { goFull(); return; }
        long n = System.currentTimeMillis();
        if (n - lastBack < 2000) finish(); else { lastBack = n; toast("Appuyez encore sur Retour pour quitter"); }
    }

    @Override protected void onStart() { super.onStart(); if (playing) player.setPlayWhenReady(true); }

    @Override protected void onStop() { super.onStop(); player.setPlayWhenReady(false); }

    @Override protected void onDestroy() {
        dead = true; pool.shutdownNow(); player.release();
        super.onDestroy();
    }
}
