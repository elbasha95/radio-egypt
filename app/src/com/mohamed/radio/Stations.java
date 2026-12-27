package com.mohamed.radio;

import java.util.ArrayList;
import java.util.List;

/** محطات تم التحقق من روابط بثها فعليًا (رد 200 + صوت فعلي) بتاريخ 2026-12-26. */
public class Stations {
    public static final String CAT_QURAN = "قرآن ودين";
    public static final String CAT_MUSIC = "أغاني";
    public static final String CAT_NEWS = "أخبار ورياضة";
    public static final String CAT_DRAMA = "دراما";
    /** محطات غير واضحة التصنيف: تظهر في «الكل» و«أخرى» فقط، ولا تلوّث التبويبات المتخصصة. */
    public static final String CAT_OTHER = "أخرى";
    public static final String[] CATEGORIES =
            {"الكل", CAT_QURAN, CAT_MUSIC, CAT_NEWS, CAT_DRAMA, CAT_OTHER};

    public static class Station {
        public final String id, name, info, url, category;
        /** وسوم Radio Browser الأصلية (لإعادة التصنيف بدقة)، قد تكون فارغة. */
        public final String tags;
        public final boolean custom;
        /** محطة مفضلة احتُفظ بها رغم فشل فحصها في آخر تحديث تلقائي. */
        public final boolean maybeBroken;
        public Station(String id, String name, String info, String url, String category) {
            this(id, name, info, url, category, false);
        }
        public Station(String id, String name, String info, String url, String category, boolean custom) {
            this(id, name, info, url, category, custom, false);
        }
        public Station(String id, String name, String info, String url, String category,
                       boolean custom, boolean maybeBroken) {
            this(id, name, info, url, category, custom, maybeBroken, "");
        }
        public Station(String id, String name, String info, String url, String category,
                       boolean custom, boolean maybeBroken, String tags) {
            // دفاعي (2.5): لا حقول null أبدًا، وتصنيف غير معروف يذهب «أخرى»
            // حتى لا تنهار الواجهة أو الفلترة بسبب بيانات محفوظة قديمة/تالفة.
            this.id = id == null ? "" : id;
            this.name = name == null ? "" : name;
            this.info = info == null ? "" : info;
            this.url = url == null ? "" : url;
            this.category = isKnownCategory(category) ? category : CAT_OTHER;
            this.custom = custom;
            this.maybeBroken = maybeBroken;
            this.tags = tags == null ? "" : tags;
        }
        public static boolean isKnownCategory(String cat) {
            return CAT_QURAN.equals(cat) || CAT_MUSIC.equals(cat)
                    || CAT_NEWS.equals(cat) || CAT_DRAMA.equals(cat)
                    || CAT_OTHER.equals(cat);
        }
        public Station withMaybeBroken(boolean broken) {
            if (broken == maybeBroken) return this;
            return new Station(id, name, info, url, category, custom, broken, tags);
        }
        public Station withCategory(String cat) {
            if (cat != null && cat.equals(category)) return this;
            return new Station(id, name, info, url, cat, custom, maybeBroken, tags);
        }
    }

    public static final List<Station> ALL = new ArrayList<Station>();
    static {
        ALL.add(new Station("quran_cairo", "إذاعة القرآن الكريم من القاهرة", "98.2 FM • قرآن وبرامج دينية",
                "https://stream.radiojar.com/8s5u5tpdtwzuv", CAT_QURAN));
        ALL.add(new Station("nogoum", "نجوم FM", "100.6 FM • أغاني وبرامج",
                "https://stream.zeno.fm/qb1zvsykm98uv", CAT_MUSIC));
        ALL.add(new Station("radio9090", "راديو 9090", "90.9 FM • أغاني وبرامج",
                "https://9090streaming.mobtada.com/9090FMEGYPT", CAT_MUSIC));
        ALL.add(new Station("onsport", "ON Sport FM", "93.7 FM • رياضة",
                "https://carina.streamerr.co:2020/stream/OnSportFM", CAT_NEWS));
        ALL.add(new Station("hits882", "راديو هيتس", "88.2 FM • أغاني عربية",
                "https://radiohits882.radioca.st/;", CAT_MUSIC));
        ALL.add(new Station("mix878", "ميكس FM", "87.8 FM • أغاني منوعة",
                "https://stream.zeno.fm/na3vpvn10qruv", CAT_MUSIC));
        ALL.add(new Station("omkalthom", "أم كلثوم", "كلاسيكيات الزمن الجميل",
                "https://stream.zeno.fm/zsgrfxg71s8uv", CAT_MUSIC));
        ALL.add(new Station("nineties", "تسعينات FM", "أغاني التسعينات",
                "https://eu1.fastcast4u.com/proxy/prontofm?mp=/1", CAT_MUSIC));
        ALL.add(new Station("amrdiab", "راديو عمرو دياب", "أغاني الهضبة",
                "https://stream.zeno.fm/xa4yhh4k838uv", CAT_MUSIC));
        ALL.add(new Station("elissa", "راديو إليسا", "أغاني رومانسية",
                "https://stream.zeno.fm/v7n499m8ckhvv", CAT_MUSIC));
        ALL.add(new Station("arabmix", "Arab Mix FM", "أغاني عربية منوعة",
                "https://stream.zeno.fm/wvqgc9kb1d0uv", CAT_MUSIC));
        ALL.add(new Station("gowaya", "راديو جوّايا", "موسيقى مصرية مستقلة",
                "https://radio.gowayaband.com/live.mp3", CAT_MUSIC));
        ALL.add(new Station("drama", "دراما عربية", "مسلسلات إذاعية",
                "https://stream.zeno.fm/egynebf171zuv.acc", CAT_DRAMA));
        ALL.add(new Station("sotak", "راديو صوتك", "برامج منوعة",
                "https://radio.radiosotak.com/sotak_128", CAT_NEWS));
        ALL.add(new Station("wayak", "راديو وياك", "برامج مصرية منوعة",
                "https://work.radiowayak.org/listen/live/live.mp3", CAT_NEWS));
        ALL.add(new Station("awwab", "إذاعة أوّاب — القرآن الكريم", "قرآن كريم من القاهرة",
                "https://awwabradio.com/cairo", CAT_QURAN));
        ALL.add(new Station("mustafa_ismail", "الشيخ مصطفى إسماعيل", "تلاوات قرآنية",
                "https://qurango.net/radio/mustafa_ismail", CAT_QURAN));
        ALL.add(new Station("hussary", "الشيخ محمود خليل الحصري", "المصحف المرتل",
                "https://qurango.net/radio/mahmoud_khalil_alhussary", CAT_QURAN));
        ALL.add(new Station("mishary", "الشيخ مشاري العفاسي", "تلاوات قرآنية",
                "https://qurango.net/radio/mishary_alafasi", CAT_QURAN));
        ALL.add(new Station("yasser", "الشيخ ياسر الدوسري", "تلاوات قرآنية",
                "https://qurango.net/radio/yasser_aldosari", CAT_QURAN));
        ALL.add(new Station("minshawi", "الشيخ محمد صديق المنشاوي", "تلاوات قرآنية",
                "https://radio.xecod.com/station/alminshawi", CAT_QURAN));
        ALL.add(new Station("abdulbasit", "الشيخ عبد الباسط عبد الصمد", "تلاوات قرآنية",
                "https://radio.xecod.com/station/abdulbasit", CAT_QURAN));
    }

    public static Station byId(String id) {
        if (id == null) return null;
        for (Station s : ALL) if (s.id.equals(id)) return s;
        return null;
    }
}
