package com.mohamed.radio;

import android.content.Context;
import android.content.SharedPreferences;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import org.junit.Test;
import org.junit.runner.RunWith;
import org.robolectric.Robolectric;
import org.robolectric.RobolectricTestRunner;
import org.robolectric.RuntimeEnvironment;
import org.robolectric.annotation.Config;
import org.robolectric.android.controller.ActivityController;

import java.util.HashSet;
import java.util.Set;

import static org.junit.Assert.*;

@RunWith(RobolectricTestRunner.class)
@Config(manifest = Config.NONE)
public class LaunchTest {

    private String allText(View v) {
        StringBuilder sb = new StringBuilder();
        if (v instanceof TextView) sb.append(((TextView) v).getText()).append('\n');
        if (v instanceof ViewGroup) {
            ViewGroup g = (ViewGroup) v;
            for (int i = 0; i < g.getChildCount(); i++) sb.append(allText(g.getChildAt(i)));
        }
        return sb.toString();
    }

    private void seedHisData() {
        Context ctx = RuntimeEnvironment.getApplication();
        SharedPreferences p = ctx.getSharedPreferences("radio", Context.MODE_PRIVATE);
        // بيانات شبيهة بما عند محمد بعد تحديث تلقائي في 2.1/2.2
        Stations.Station[] auto = {
            new Stations.Station("disc_1", "إذاعة القرآن الكريم", "مصر • classical",
                    "https://example.com/quran", "أغاني", true, false, "classical"),
            new Stations.Station("disc_2", "إذاعة القرآن الكريم من القاهرة", "Egypt",
                    "https://example.com/quran2", "قرآن ودين", true, false, ""),
            new Stations.Station("disc_3", "الشيخ مشاري العفاسي", "Egypt",
                    "https://example.com/mishary", "أغاني", true, false, ""),
            new Stations.Station("disc_4", "Nogoum FM", "Egypt",
                    "https://example.com/nogoum", "أغاني", true, false, "music"),
            new Stations.Station("disc_5", "محطة غريبة", "", "https://example.com/x",
                    "تصنيف-قديم", true, false, ""),
        };
        StringBuilder sb = new StringBuilder();
        for (Stations.Station s : auto) {
            if (sb.length() > 0) sb.append('\n');
            sb.append(StationStore.serialize(s));
        }
        Set<String> fav = new HashSet<String>();
        fav.add("disc_4");
        p.edit()
            .putString("auto_stations", sb.toString())
            .putLong("last_auto_update", System.currentTimeMillis() - 3600000)
            .putStringSet("favorites", fav)
            .putString("last_station", StationStore.serialize(auto[3]))
            .putString("recent_ids", "disc_4,disc_1,deleted_id")
            .putInt("theme", 0)
            .commit();
    }

    private void launchAndAssert(String label) {
        ActivityController<MainActivity> c = Robolectric.buildActivity(MainActivity.class);
        c.create().start().resume().visible();
        MainActivity a = c.get();
        View content = a.findViewById(android.R.id.content);
        String text = allText(content);
        System.out.println("=== " + label + " ===\n" + text);
        assertFalse(label + ": fallback screen shown!", text.contains("حدث خطأ في تحميل الواجهة"));
        assertTrue(label + ": title missing", text.contains("راديو مصر"));
        c.pause().stop().destroy();
    }

    @Test @Config(sdk = 35)
    public void launchFresh35() { launchAndAssert("fresh sdk35"); }

    @Test @Config(sdk = 35)
    public void launchWithHisData35() { seedHisData(); launchAndAssert("his data sdk35"); }

    @Test @Config(sdk = 34)
    public void launchWithHisData34() { seedHisData(); launchAndAssert("his data sdk34"); }

    @Test @Config(sdk = 33)
    public void launchWithHisData33() { seedHisData(); launchAndAssert("his data sdk33"); }

    @Test @Config(sdk = 30)
    public void launchWithHisData30() { seedHisData(); launchAndAssert("his data sdk30"); }

    @Test @Config(sdk = 29)
    public void launchWithHisData29() { seedHisData(); launchAndAssert("his data sdk29"); }

    @Test @Config(sdk = 35)
    public void launchCorruptData35() {
        Context ctx = RuntimeEnvironment.getApplication();
        SharedPreferences p = ctx.getSharedPreferences("radio", Context.MODE_PRIVATE);
        p.edit()
            .putString("auto_stations", "garbage|line\n!!!notbase64!!!\n||||")
            .putString("custom_stations", "x")
            .putString("favorite_stations", "")
            .putInt("last_auto_update", 12345)      // نوع غلط: int بدل long
            .putString("theme", "dark")              // نوع غلط: String بدل int
            .putString("big_font", "yes")            // نوع غلط
            .putString("favorites", "not-a-set")     // نوع غلط
            .putString("last_station", "broken")
            .putString("recent_ids", ",,,")
            .commit();
        launchAndAssert("corrupt data sdk35");
        // فتحتان متتاليتان
        launchAndAssert("corrupt data sdk35 second open");
    }

    @Test @Config(sdk = 26)
    public void launchWithHisData26() { seedHisData(); launchAndAssert("his data sdk26"); }
}
