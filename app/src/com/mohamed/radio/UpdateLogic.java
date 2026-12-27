package com.mohamed.radio;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * منطق نقي (بدون أندرويد) لاختيار ودمج وتصنيف وفلترة المحطات — قابل للاختبار.
 *
 * إصلاح 2.4: كان كل ما لا يُعرف تصنيفه يقع افتراضيًا في «أغاني»، فتلوّث
 * تبويب الأغاني بمحطات قرآن/أخبار، وكانت كلمات التصنيف قليلة (محطة شيخ
 * بلا كلمة «قرآن» تُصنّف أغاني). الآن التصنيف بنقاط من الاسم والوسوم،
 * وغير الواضح يذهب إلى «أخرى» فلا يظهر إلا في «الكل» و«أخرى».
 */
public class UpdateLogic {

    public static class Candidate {
        public final Stations.Station station;
        public final boolean egyptian;
        public final int votes;
        public final int clicks;
        public Candidate(Stations.Station station, boolean egyptian, int votes, int clicks) {
            this.station = station; this.egyptian = egyptian;
            this.votes = votes; this.clicks = clicks;
        }
    }

    public static class MergeResult {
        public final List<Stations.Station> stations;
        public final int removedOld;
        public final int keptFavorites;
        public MergeResult(List<Stations.Station> stations, int removedOld, int keptFavorites) {
            this.stations = stations; this.removedOld = removedOld;
            this.keptFavorites = keptFavorites;
        }
    }

    // ---------- تطبيع النص العربي/الإنجليزي للمقارنة والبحث والتصنيف ----------
    public static String normalizeText(String s) {
        if (s == null) return "";
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < s.length(); i++) {
            char c = s.charAt(i);
            if (c >= '\u064B' && c <= '\u0652') continue;      // تشكيل
            if (c == '\u0640') continue;                        // تطويل ـ
            if (c == 'إ' || c == 'أ' || c == 'آ' || c == 'ٱ') c = 'ا';
            else if (c == 'ة') c = 'ه';
            else if (c == 'ى' || c == 'ئ') c = 'ي';
            else if (c == 'ؤ') c = 'و';
            else if (!Character.isLetterOrDigit(c)) c = ' ';
            sb.append(Character.toLowerCase(c));
        }
        return sb.toString().replaceAll("\\s+", " ").trim();
    }

    public static String normalizeUrl(String url) {
        if (url == null) return "";
        String u = url.trim();
        while (u.endsWith("/") && u.length() > 8) u = u.substring(0, u.length() - 1);
        int scheme = u.indexOf("://");
        if (scheme > 0) {
            int hostEnd = u.indexOf('/', scheme + 3);
            if (hostEnd < 0) hostEnd = u.length();
            u = u.substring(0, hostEnd).toLowerCase() + u.substring(hostEnd);
        }
        return u;
    }

    public static String normalizeName(String name) {
        return normalizeText(name);
    }

    // ---------- تصنيف المحطات المكتشفة ----------
    private static final String[] QURAN_WORDS = {
            "قران", "quran", "koran", "تلاوه", "تلاوات", "مصحف", "شيخ", "sheikh",
            "shaikh", "اسلامي", "اسلاميه", "اسلام", "islam", "ديني", "دينيه",
            "اذكار", "احاديث", "حديث نبوي", "دعاء", "اناشيد", "نشيد ديني",
            "recitation", "tilawah", "nasheed", "religious", "اواب", "awwab",
            "العفاسي", "الحصري", "المنشاوي", "عبد الباسط", "الدوسري", "المعيقلي",
            "السديس", "الشريم", "الغامدي", "القطامي", "مصطفي اسماعيل",
            "رقيه شرعيه", "فتاوي", "سيره نبويه", "نور علي نور", "اذاعه القران"};
    private static final String[] MUSIC_WORDS = {
            "اغاني", "اغنيه", "طرب", "موسيقي", "music", "musical", "هيتس", "hits",
            "ميكس", "mix", "شعبي", "مهرجان", "رومانسي", "كلاسيكيات", "pop",
            "rock", "jazz", "dance", "نجوم", "تسعينات", "ام كلثوم", "عمرو دياب",
            "اليسا", "فيروز", "عبد الحليم", "جوايا", "روتانا", "ميلودي", "نغم",
            "مزاج", "هيت راديو", "top 40", "charts"};
    private static final String[] NEWS_WORDS = {
            "اخبار", "news", "رياضه", "رياضي", "sport", "sports", "كوره",
            "كره قدم", "football", "talk", "حوار", "الشرق الاوسط", "صوت العرب",
            "البرنامج العام", "الشباب والرياضه", "اون سبورت", "on sport",
            "صوتك", "وياك", "جمهوريه مصر", "اذاعه مصر الاخباريه", "الاخباريه"};
    private static final String[] DRAMA_WORDS = {
            "دراما", "drama", "مسلسل", "مسلسلات", "تمثيليه", "مسرح",
            "قصص اذاعيه", "radio drama", "soap"};
    /** كلمات ضعيفة: لا تحسم وحدها أمام كلمة قوية في الاسم (مثل classical لمحطة قرآن). */
    private static final String[] MUSIC_WEAK = {"classical", "كلاسيك"};

    // كلمات مفتاحية مطبّعة مرة واحدة (2.5): كان تطبيع كل كلمة عند كل تصنيف
    // يجعل بدء التشغيل بطيئًا جدًا مع قائمة كبيرة (all() تُستدعى مرات كثيرة).
    private static String[] normalizedWords(String[] words) {
        String[] out = new String[words.length];
        for (int i = 0; i < words.length; i++) out[i] = normalizeText(words[i]);
        return out;
    }
    private static final String[] QURAN_N = normalizedWords(QURAN_WORDS);
    private static final String[] MUSIC_N = normalizedWords(MUSIC_WORDS);
    private static final String[] NEWS_N = normalizedWords(NEWS_WORDS);
    private static final String[] DRAMA_N = normalizedWords(DRAMA_WORDS);
    private static final String[] MUSIC_WEAK_N = normalizedWords(MUSIC_WEAK);
    private static final Map<String, String> CLASSIFY_CACHE =
            new HashMap<String, String>();

    private static int score(String normalized, String[] normalizedWords, int weight) {
        int total = 0;
        String padded = " " + normalized + " ";
        for (String kw : normalizedWords) {
            if (!kw.isEmpty() && padded.contains(kw)) total += weight;
        }
        return total;
    }

    /**
     * تصنيف من الاسم (وزن أعلى) والوسوم/المعلومات. غير الواضح أو المتعادل
     * يذهب إلى «أخرى» حتى لا يظهر في تبويب متخصص بالخطأ.
     */
    public static String classify(String name, String tagsAndInfo) {
        String cacheKey = (name == null ? "" : name) + "\u0001"
                + (tagsAndInfo == null ? "" : tagsAndInfo);
        synchronized (CLASSIFY_CACHE) {
            String cached = CLASSIFY_CACHE.get(cacheKey);
            if (cached != null) return cached;
        }
        String result = classifyUncached(name, tagsAndInfo);
        synchronized (CLASSIFY_CACHE) {
            if (CLASSIFY_CACHE.size() > 2000) CLASSIFY_CACHE.clear();
            CLASSIFY_CACHE.put(cacheKey, result);
        }
        return result;
    }

    private static String classifyUncached(String name, String tagsAndInfo) {
        String n = normalizeText(name);
        String t = normalizeText(tagsAndInfo);
        int quran = score(n, QURAN_N, 3) + score(t, QURAN_N, 2);
        int music = score(n, MUSIC_N, 3) + score(t, MUSIC_N, 2)
                + score(n, MUSIC_WEAK_N, 1) + score(t, MUSIC_WEAK_N, 1);
        int news = score(n, NEWS_N, 3) + score(t, NEWS_N, 2);
        int drama = score(n, DRAMA_N, 3) + score(t, DRAMA_N, 2);
        int best = Math.max(Math.max(quran, music), Math.max(news, drama));
        if (best <= 0) return Stations.CAT_OTHER;
        int winners = 0;
        String result = Stations.CAT_OTHER;
        if (quran == best) { winners++; result = Stations.CAT_QURAN; }
        if (music == best) { winners++; result = Stations.CAT_MUSIC; }
        if (news == best) { winners++; result = Stations.CAT_NEWS; }
        if (drama == best) { winners++; result = Stations.CAT_DRAMA; }
        return winners == 1 ? result : Stations.CAT_OTHER;
    }

    /**
     * إعادة تصنيف محطة محفوظة: المدمجة (أو نسخة منها بنفس الرابط) تحتفظ
     * ببياناتها وتصنيفها الموثق، والمكتشفة تُصنّف من اسمها ووسومها ومعلوماتها.
     */
    public static Stations.Station reclassify(Stations.Station s) {
        if (s == null) return null;
        for (Stations.Station b : Stations.ALL) {
            if (b.id.equals(s.id) || normalizeUrl(b.url).equals(normalizeUrl(s.url)))
                return b.withMaybeBroken(s.maybeBroken);
        }
        return s.withCategory(classify(s.name, s.tags + " " + s.info));
    }

    public static List<Stations.Station> reclassifyAll(List<Stations.Station> in) {
        List<Stations.Station> out = new ArrayList<Stations.Station>();
        if (in == null) return out;
        for (Stations.Station s : in) {
            if (s == null) continue;
            try { out.add(reclassify(s)); }
            catch (Throwable t) { out.add(s); } // عنصر تالف لا يوقف الباقي
        }
        return out;
    }

    // ---------- إزالة التكرار (رابط أو اسم شبه متطابق) ----------
    private static final Set<String> NAME_STOP = new HashSet<String>();
    private static final Set<String> NAME_EXTRA_OK = new HashSet<String>();
    static {
        String[] stop = {"اذاعه", "راديو", "محطه", "radio", "station", "fm", "اف", "ام",
                "egypt", "the", "live", "مباشر", "بث"};
        for (String w : stop) NAME_STOP.add(w);
        String[] extra = {"من", "قاهره", "cairo", "مصر", "egypt", "سعوديه", "رياض",
                "جده", "كويت", "دبي", "امارات", "اردن", "عمان", "لبنان", "بيروت",
                "سوريا", "دمشق", "مغرب", "جزاير", "تونس", "ليبيا", "عراق", "بغداد",
                "فلسطين", "غزه", "يمن", "سودان", "خرطوم", "قطر", "دوحه", "بحرين",
                "منامه", "شيخ", "دكتور", "استاذ"};
        for (String w : extra) NAME_EXTRA_OK.add(w);
    }

    /** كلمات الاسم المميزة بعد حذف كلمات عامة و«ال» التعريف. */
    public static Set<String> nameTokens(String name) {
        Set<String> out = new HashSet<String>();
        for (String tok : normalizeText(name).split(" ")) {
            if (tok.isEmpty() || NAME_STOP.contains(tok)) continue;
            if (tok.startsWith("ال") && tok.length() > 4) tok = tok.substring(2);
            if (!tok.isEmpty() && !NAME_STOP.contains(tok)) out.add(tok);
        }
        return out;
    }

    /**
     * هل الاسمان لنفس المحطة؟ تطابق كلمات، أو أحدهما جزء من الآخر والزيادة
     * مجرد مكان/لقب (مثل «إذاعة القرآن الكريم» و«…من القاهرة»).
     */
    public static boolean sameStationName(String a, String b) {
        Set<String> ta = nameTokens(a), tb = nameTokens(b);
        if (ta.isEmpty() || tb.isEmpty()) return false;
        if (ta.equals(tb)) return true;
        Set<String> small = ta.size() <= tb.size() ? ta : tb;
        Set<String> big = small == ta ? tb : ta;
        if (small.size() < 2 || !big.containsAll(small)) return false;
        for (String tok : big)
            if (!small.contains(tok) && !NAME_EXTRA_OK.contains(tok)) return false;
        return true;
    }

    public static boolean isDuplicate(Stations.Station a, Stations.Station b) {
        if (a == null || b == null) return false;
        return normalizeUrl(a.url).equals(normalizeUrl(b.url))
                || sameStationName(a.name, b.name);
    }

    private static int preference(Stations.Station s, Set<String> favoriteIds) {
        int p = 0;
        if (favoriteIds != null && favoriteIds.contains(s.id)) p += 4;
        if (!s.custom) p += 2;               // المدمجة الموثقة قبل المكتشفة
        if (!s.maybeBroken) p += 1;
        return p;
    }

    /**
     * إزالة التكرار بالرابط أو الاسم شبه المتطابق، مع تفضيل المفضلة ثم
     * المدمجة ثم السليمة، والحفاظ على ترتيب أول ظهور.
     */
    public static List<Stations.Station> dedupePreferring(List<Stations.Station> in,
                                                          Set<String> favoriteIds) {
        List<Stations.Station> out = new ArrayList<Stations.Station>();
        if (in == null) return out;
        for (Stations.Station s : in) {
            if (s == null || s.url == null || s.url.trim().isEmpty()) continue;
            int dupAt = -1;
            for (int i = 0; i < out.size(); i++)
                if (isDuplicate(out.get(i), s)) { dupAt = i; break; }
            if (dupAt < 0) out.add(s);
            else if (preference(s, favoriteIds) > preference(out.get(dupAt), favoriteIds))
                out.set(dupAt, s);
        }
        return out;
    }

    public static List<Stations.Station> dedupe(List<Stations.Station> in) {
        return dedupePreferring(in, null);
    }

    // ---------- فلترة صارمة للتبويبات/المفضلة/البحث ----------
    /**
     * كل تبويب يعرض محطات تصنيفه فقط، و«الكل» يعرض الجميع.
     * زر المفضلة عند تفعيله يعرض المفضلة فقط (دون خلط مع التبويب)،
     * والبحث يعمل داخل النتيجة الحالية (التبويب أو المفضلة).
     * المفضلة تظهر أولًا مع الحفاظ على الترتيب الأصلي داخل كل مجموعة.
     */
    public static List<Stations.Station> filterStations(List<Stations.Station> all,
                                                        String category,
                                                        boolean favOnly,
                                                        Set<String> favoriteIds,
                                                        String query) {
        String q = normalizeText(query);
        List<Stations.Station> out = new ArrayList<Stations.Station>();
        if (all == null) return out;
        for (Stations.Station s : all) {
            if (s == null) continue;
            if (favOnly) {
                if (favoriteIds == null || !favoriteIds.contains(s.id)) continue;
            } else if (category != null && !"الكل".equals(category)
                    && !category.equals(s.category)) {
                continue;
            }
            if (!q.isEmpty()) {
                String hay = normalizeText(s.name + " " + s.info + " "
                        + s.category + " " + s.tags);
                if (!hay.contains(q)) continue;
            }
            out.add(s);
        }
        final Set<String> fav = favoriteIds;
        Collections.sort(out, new Comparator<Stations.Station>() {
            @Override public int compare(Stations.Station a, Stations.Station b) {
                boolean fa = fav != null && fav.contains(a.id);
                boolean fb = fav != null && fav.contains(b.id);
                if (fa != fb) return fa ? -1 : 1;
                return 0; // فرز مستقر: يحافظ على الترتيب الأصلي
            }
        });
        return out;
    }

    /** عدد المحطات في كل تبويب (بما فيه «الكل» و«أخرى»). */
    public static Map<String, Integer> categoryCounts(List<Stations.Station> all) {
        Map<String, Integer> counts = new HashMap<String, Integer>();
        for (String cat : Stations.CATEGORIES) counts.put(cat, 0);
        if (all == null) return counts;
        for (Stations.Station s : all) {
            if (s == null) continue;
            counts.put("الكل", counts.get("الكل") + 1);
            Integer c = s.category == null ? null : counts.get(s.category);
            if (c != null) counts.put(s.category, c + 1);
            else counts.put(Stations.CAT_OTHER, counts.get(Stations.CAT_OTHER) + 1);
        }
        return counts;
    }

    // ---------- اختيار مرشحي التحديث التلقائي ودمجهم ----------
    private static void sortByPopularity(List<Candidate> list) {
        Collections.sort(list, new Comparator<Candidate>() {
            @Override public int compare(Candidate a, Candidate b) {
                if (a.votes != b.votes) return b.votes - a.votes;
                return b.clicks - a.clicks;
            }
        });
    }

    /**
     * اختيار مرشحي الفحص: مصرية أولًا (حتى maxEgyptian) ثم عربية،
     * بحد أقصى total محطة، مرتبة بالتصويت/النقرات، دون تكرار.
     */
    public static List<Candidate> selectCandidates(List<Candidate> egyptian,
                                                   List<Candidate> arabic,
                                                   int maxEgyptian, int total) {
        List<Candidate> eg = new ArrayList<Candidate>(egyptian);
        List<Candidate> ar = new ArrayList<Candidate>(arabic);
        sortByPopularity(eg);
        sortByPopularity(ar);
        List<Candidate> out = new ArrayList<Candidate>();
        int egTaken = 0;
        for (Candidate c : eg) {
            if (out.size() >= total || egTaken >= maxEgyptian) break;
            if (addCandidate(out, c)) egTaken++;
        }
        for (Candidate c : ar) {
            if (out.size() >= total) break;
            addCandidate(out, c);
        }
        // لو العربية أقل من المتوقع، أكمل من المصرية المتبقية حتى الحد الكلي
        for (Candidate c : eg) {
            if (out.size() >= total) break;
            addCandidate(out, c);
        }
        return out;
    }

    private static boolean addCandidate(List<Candidate> out, Candidate c) {
        if (c == null || c.station == null) return false;
        if (normalizeUrl(c.station.url).isEmpty()) return false;
        for (Candidate e : out) if (isDuplicate(e.station, c.station)) return false;
        out.add(c);
        return true;
    }

    /**
     * القائمة بعد التحديث = المحطات الشغالة المكتشفة + مفضلة المستخدم السابقة
     * (حتى لو فشل فحصها، وتُعلَّم بأنها قد لا تعمل). القديم غير المفضل الذي
     * لم ينجح/لم يظهر يُزال. عند تطابق محطة مكتشفة مع سابقة مفضلة أو مدمجة
     * (رابطًا أو اسمًا) نحتفظ ببيانات السابقة حتى لا تنكسر المفضلة والسجل
     * ولا تتكرر المحطة باسمين متقاربين.
     */
    public static MergeResult merge(List<Stations.Station> previous,
                                    List<Stations.Station> working,
                                    Set<String> favoriteIds,
                                    Set<String> failedUrls) {
        if (favoriteIds == null) favoriteIds = new HashSet<String>();
        if (previous == null) previous = new ArrayList<Stations.Station>();
        if (working == null) working = new ArrayList<Stations.Station>();
        List<Stations.Station> result = new ArrayList<Stations.Station>();
        for (Stations.Station w : dedupePreferring(working, favoriteIds)) {
            Stations.Station chosen = reclassify(w);
            for (Stations.Station p : previous) {
                if (isDuplicate(p, w)
                        && (favoriteIds.contains(p.id) || !p.custom
                                || normalizeUrl(p.url).equals(normalizeUrl(w.url)))) {
                    chosen = reclassify(p).withMaybeBroken(false);
                    break;
                }
            }
            boolean already = false;
            for (Stations.Station r : result)
                if (isDuplicate(r, chosen)) { already = true; break; }
            if (!already) result.add(chosen);
        }
        int keptFavorites = 0;
        for (Stations.Station p : previous) {
            if (!favoriteIds.contains(p.id)) continue;
            boolean already = false;
            for (Stations.Station r : result)
                if (isDuplicate(r, p)) { already = true; break; }
            if (already) continue;
            boolean failed = failedUrls != null
                    && failedUrls.contains(normalizeUrl(p.url));
            result.add(reclassify(p).withMaybeBroken(failed || p.maybeBroken));
            keptFavorites++;
        }
        int removed = 0;
        for (Stations.Station p : previous) {
            if (favoriteIds.contains(p.id)) continue;
            boolean present = false;
            for (Stations.Station r : result)
                if (isDuplicate(r, p)) { present = true; break; }
            if (!present) removed++;
        }
        return new MergeResult(result, removed, keptFavorites);
    }
}
