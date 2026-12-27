package com.mohamed.radio;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** حفظ المحطات المكتشفة والمفضلة وآخر محطة وسجل الاستماع في SharedPreferences. */
public class StationStore {
    private static final Charset UTF8 = Charset.forName("UTF-8");

    public static SharedPreferences prefs(Context c) {
        return c.getSharedPreferences("radio", Context.MODE_PRIVATE);
    }

    // قراءات دفاعية (2.5): نوع محفوظ مختلف/تالف لا ينهار التطبيق أبدًا
    public static String safeGetString(Context c, String key) {
        try {
            String v = prefs(c).getString(key, "");
            return v == null ? "" : v;
        } catch (Throwable t) { return ""; }
    }
    public static boolean safeGetBoolean(Context c, String key, boolean def) {
        try { return prefs(c).getBoolean(key, def); }
        catch (Throwable t) { return def; }
    }
    public static long safeGetLong(Context c, String key, long def) {
        try { return prefs(c).getLong(key, def); }
        catch (Throwable t) { return def; }
    }

    public static int safeGetInt(Context c, String key, int def) {
        try { return prefs(c).getInt(key, def); }
        catch (Throwable t) { return def; }
    }

    private static String enc(String s) {
        return Base64.encodeToString((s == null ? "" : s).getBytes(UTF8), Base64.NO_WRAP);
    }
    private static String dec(String s) {
        try { return new String(Base64.decode(s, Base64.NO_WRAP), UTF8); }
        catch (Exception e) { return ""; }
    }

    public static String serialize(Stations.Station s) {
        if (s == null) return "";
        return enc(s.id) + "|" + enc(s.name) + "|" + enc(s.info) + "|" + enc(s.url)
                + "|" + enc(s.category) + "|" + (s.maybeBroken ? "1" : "0")
                + "|" + enc(s.tags);
    }
    public static Stations.Station deserialize(String line) {
        try { return deserializeInternal(line); } catch (Throwable t) { return null; }
    }
    private static Stations.Station deserializeInternal(String line) {
        if (line == null || line.trim().isEmpty()) return null;
        String[] p = line.split("\\|", -1);
        if (p.length < 5) return null;
        boolean broken = p.length > 5 && "1".equals(p[5]);
        String tags = p.length > 6 ? dec(p[6]) : "";
        return new Stations.Station(dec(p[0]), dec(p[1]), dec(p[2]), dec(p[3]), dec(p[4]),
                true, broken, tags);
    }

    private static List<Stations.Station> readList(Context c, String key) {
        List<Stations.Station> out = new ArrayList<Stations.Station>();
        String raw = safeGetString(c, key);
        if (raw != null && !raw.isEmpty()) {
            for (String line : raw.split("\n")) {
                try {
                    Stations.Station s = deserialize(line);
                    if (s != null && s.url != null && !s.url.isEmpty()) out.add(s);
                } catch (Throwable t) { /* سطر تالف يُتخطى */ }
            }
        }
        return out;
    }

    private static String writeList(List<Stations.Station> list) {
        StringBuilder sb = new StringBuilder();
        if (list == null) return "";
        for (Stations.Station x : list) {
            if (x == null) continue;
            if (sb.length() > 0) sb.append('\n');
            sb.append(serialize(x));
        }
        return sb.toString();
    }

    public static List<Stations.Station> customStations(Context c) {
        return readList(c, "custom_stations");
    }

    /** محطات آخر تحديث تلقائي ناجح (فارغة إن لم يحدث تحديث بعد). */
    public static List<Stations.Station> autoStations(Context c) {
        return readList(c, "auto_stations");
    }

    public static boolean hasAutoUpdate(Context c) {
        return safeGetLong(c, "last_auto_update", 0) > 0;
    }

    public static long lastAutoUpdate(Context c) {
        return safeGetLong(c, "last_auto_update", 0);
    }

    /** لقطات محطات المفضلة حتى لا تضيع عند استبدال القائمة بالتحديث. */
    public static List<Stations.Station> favoriteSnapshots(Context c) {
        return readList(c, "favorite_stations");
    }

    public static void saveFavoriteSnapshot(Context c, Stations.Station s) {
        List<Stations.Station> list = favoriteSnapshots(c);
        for (int i = list.size() - 1; i >= 0; i--)
            if (s.id.equals(list.get(i).id)
                    || UpdateLogic.normalizeUrl(list.get(i).url)
                            .equals(UpdateLogic.normalizeUrl(s.url))) list.remove(i);
        list.add(s);
        prefs(c).edit().putString("favorite_stations", writeList(list)).apply();
    }

    public static void removeFavoriteSnapshot(Context c, String id) {
        List<Stations.Station> list = favoriteSnapshots(c);
        for (int i = list.size() - 1; i >= 0; i--)
            if (id != null && id.equals(list.get(i).id)) list.remove(i);
        prefs(c).edit().putString("favorite_stations", writeList(list)).apply();
    }

    /**
     * حفظ نتيجة تحديث تلقائي ناجح: القائمة الجديدة تصبح الأساسية،
     * والمحطات المحفوظة يدويًا غير المفضلة تُنقّى حتى لا تعود محطات فاشلة.
     */
    public static void saveAutoUpdate(Context c, List<Stations.Station> stations) {
        Set<String> fav = favorites(c);
        List<Stations.Station> keepCustom = new ArrayList<Stations.Station>();
        for (Stations.Station x : customStations(c))
            if (fav.contains(x.id)) keepCustom.add(x);
        prefs(c).edit()
                .putString("auto_stations", writeList(stations))
                .putString("custom_stations", writeList(keepCustom))
                .putLong("last_auto_update", System.currentTimeMillis())
                .apply();
    }

    /**
     * كل المحطات: قائمة آخر تحديث تلقائي إن وجدت، وإلا المدمجة، ثم المحفوظة
     * والمفضلة — بعد إعادة تصنيف المكتشفة وإزالة التكرار بالرابط أو الاسم
     * شبه المتطابق (مع تفضيل المفضلة والمدمجة)، فلا تتكرر محطة باسمين.
     */
    private static List<Stations.Station> cachedAll;
    private static String cachedAllKey;

    public static List<Stations.Station> all(Context c) {
        try {
            // ذاكرة مؤقتة بمفتاح بصمة البيانات المحفوظة: all() تُستدعى مرات
            // كثيرة عند بدء التشغيل، وإعادة التصنيف/إزالة التكرار كل مرة بطيئة.
            String key = safeGetString(c, "auto_stations").hashCode() + ":"
                    + safeGetString(c, "custom_stations").hashCode() + ":"
                    + safeGetString(c, "favorite_stations").hashCode() + ":"
                    + favorites(c).hashCode() + ":" + hasAutoUpdate(c);
            synchronized (StationStore.class) {
                if (cachedAll != null && key.equals(cachedAllKey))
                    return new ArrayList<Stations.Station>(cachedAll);
            }
            List<Stations.Station> combined = new ArrayList<Stations.Station>();
            combined.addAll(hasAutoUpdate(c) ? autoStations(c) : Stations.ALL);
            combined.addAll(customStations(c));
            combined.addAll(favoriteSnapshots(c));
            List<Stations.Station> result = UpdateLogic.dedupePreferring(
                    UpdateLogic.reclassifyAll(combined), favorites(c));
            if (result.isEmpty()) result = new ArrayList<Stations.Station>(Stations.ALL);
            synchronized (StationStore.class) {
                cachedAll = result; cachedAllKey = key;
            }
            return new ArrayList<Stations.Station>(result);
        } catch (Throwable t) {
            // أي خطأ في البيانات المحفوظة: ارجع للمدمجة ولا تنهار
            return new ArrayList<Stations.Station>(Stations.ALL);
        }
    }

    /**
     * ترحيل 2.4 (مرة واحدة): إعادة تصنيف المحطات المحفوظة سابقًا وإزالة
     * المكرر منها، حتى تنضبط تبويبات محمد فور التثبيت دون إعادة تحديث.
     */
    public static void migrate24(Context c) {
        // دفاعي بالكامل (2.5): أي خطأ هنا كان ينهار التطبيق عند كل فتح لأن
        // علم الترحيل لا يُضبط. الآن: كل قائمة وحدها، والبيانات الأصلية لا
        // تُستبدل إلا بعد نجاح حساب البديل، والعلم يُضبط دائمًا في النهاية.
        try {
            if (safeGetBoolean(c, "cat_migration_24", false)) return;
        } catch (Throwable t) { return; }
        try {
            Set<String> fav;
            try { fav = favorites(c); } catch (Throwable t) { fav = new HashSet<String>(); }
            SharedPreferences.Editor e = prefs(c).edit();
            String[] keys = {"auto_stations", "custom_stations", "favorite_stations"};
            for (String key : keys) {
                try {
                    List<Stations.Station> before = readList(c, key);
                    if (before.isEmpty()) continue;
                    List<Stations.Station> after = UpdateLogic.dedupePreferring(
                            UpdateLogic.reclassifyAll(before), fav);
                    if (!after.isEmpty()) e.putString(key, writeList(after));
                } catch (Throwable t) { /* اترك هذه القائمة كما هي */ }
            }
            String[] singles = {"last_station", "alarm_station"};
            for (String key : singles) {
                try {
                    Stations.Station st = deserialize(safeGetString(c, key));
                    if (st != null && st.url != null && !st.url.isEmpty())
                        e.putString(key, serialize(UpdateLogic.reclassify(st)));
                } catch (Throwable t) { /* اتركها كما هي */ }
            }
            e.putBoolean("cat_migration_24", true).apply();
        } catch (Throwable t) {
            try { prefs(c).edit().putBoolean("cat_migration_24", true).apply(); }
            catch (Throwable ignored) {}
        }
    }

    public static Stations.Station find(Context c, String id) {
        if (id == null || id.isEmpty()) return null;
        try { return findInternal(c, id); } catch (Throwable t) { return null; }
    }
    private static Stations.Station findInternal(Context c, String id) {
        List<Stations.Station> all = all(c);
        for (Stations.Station s : all) if (id.equals(s.id)) return s;
        // معرف محطة حُذفت كمكررة: أعد النسخة الباقية منها حتى لا ينكسر السجل
        List<Stations.Station> raw = new ArrayList<Stations.Station>();
        raw.addAll(autoStations(c));
        raw.addAll(customStations(c));
        raw.addAll(favoriteSnapshots(c));
        for (Stations.Station r : raw) {
            if (!id.equals(r.id)) continue;
            for (Stations.Station s : all)
                if (UpdateLogic.isDuplicate(s, r)) return s;
        }
        return null;
    }

    /** يحفظ محطة مكتشفة إن لم تكن موجودة؛ يعيد المحطة المحفوظة/الموجودة. */
    public static Stations.Station saveCustom(Context c, Stations.Station s) {
        for (Stations.Station e : all(c))
            if (UpdateLogic.isDuplicate(e, s)) return e;
        List<Stations.Station> custom = customStations(c);
        custom.add(s);
        StringBuilder sb = new StringBuilder();
        for (Stations.Station x : custom) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(serialize(x));
        }
        prefs(c).edit().putString("custom_stations", sb.toString()).apply();
        return s;
    }

    public static void removeCustom(Context c, String id) {
        List<Stations.Station> custom = customStations(c);
        for (int i = custom.size() - 1; i >= 0; i--)
            if (id != null && id.equals(custom.get(i).id)) custom.remove(i);
        List<Stations.Station> auto = autoStations(c);
        for (int i = auto.size() - 1; i >= 0; i--)
            if (id != null && id.equals(auto.get(i).id)) auto.remove(i);
        prefs(c).edit()
                .putString("custom_stations", writeList(custom))
                .putString("auto_stations", writeList(auto))
                .apply();
        removeFavoriteSnapshot(c, id);
    }

    public static Set<String> favorites(Context c) {
        try {
            Set<String> stored = prefs(c).getStringSet("favorites", null);
            Set<String> out = new HashSet<String>();
            if (stored != null)
                for (String id : stored) if (id != null && !id.isEmpty()) out.add(id);
            return out;
        } catch (Throwable t) { return new HashSet<String>(); }
    }
    public static void saveFavorites(Context c, Set<String> fav) {
        prefs(c).edit().putStringSet("favorites", new HashSet<String>(fav)).apply();
    }

    public static void recordPlayed(Context c, Stations.Station s) {
        List<String> recents = recentIds(c);
        recents.remove(s.id);
        recents.add(0, s.id);
        while (recents.size() > 8) recents.remove(recents.size() - 1);
        StringBuilder sb = new StringBuilder();
        for (String id : recents) { if (sb.length() > 0) sb.append(','); sb.append(id); }
        prefs(c).edit()
                .putString("last_station", serialize(s))
                .putString("recent_ids", sb.toString())
                .apply();
    }

    public static List<String> recentIds(Context c) {
        List<String> out = new ArrayList<String>();
        String raw = safeGetString(c, "recent_ids");
        if (raw != null && !raw.isEmpty()) {
            for (String id : raw.split(",")) if (!id.isEmpty()) out.add(id);
        }
        return out;
    }

    public static Stations.Station lastStation(Context c) {
        try { return lastStationInternal(c); } catch (Throwable t) { return null; }
    }
    private static Stations.Station lastStationInternal(Context c) {
        Stations.Station s = deserialize(safeGetString(c, "last_station"));
        if (s != null && s.url != null && !s.url.isEmpty()) {
            Stations.Station known = find(c, s.id);
            if (known != null) return known;
            for (Stations.Station e : all(c))
                if (UpdateLogic.isDuplicate(e, s)) return e;
            return UpdateLogic.reclassify(s);
        }
        return null;
    }
}

