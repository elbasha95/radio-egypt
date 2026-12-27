package com.mohamed.radio;

import android.app.PendingIntent;
import android.appwidget.AppWidgetManager;
import android.appwidget.AppWidgetProvider;
import android.content.Context;
import android.content.Intent;
import android.widget.RemoteViews;

public class RadioWidgetProvider extends AppWidgetProvider {
    @Override public void onUpdate(Context context, AppWidgetManager mgr, int[] ids) {
        try { onUpdateInternal(context, mgr, ids); } catch (Throwable ignored) {}
    }

    private void onUpdateInternal(Context context, AppWidgetManager mgr, int[] ids) {
        for (int id : ids) {
            RemoteViews views = new RemoteViews(context.getPackageName(), R.layout.widget_radio);
            Stations.Station cur = RadioService.getCurrent();
            if (cur == null) cur = StationStore.lastStation(context);
            String name = cur == null ? "📻 راديو مصر" : "📻 " + cur.name;
            if (!RadioService.getNowTitle().isEmpty()
                    && RadioService.getState() == RadioService.State.PLAYING) {
                name += "\n" + RadioService.getNowTitle();
            }
            views.setTextViewText(R.id.widget_station, name);
            boolean playing = RadioService.getState() == RadioService.State.PLAYING
                    || RadioService.getState() == RadioService.State.BUFFERING
                    || RadioService.getState() == RadioService.State.RECONNECTING;
            views.setTextViewText(R.id.widget_play, playing ? "⏸" : "▶");
            views.setOnClickPendingIntent(R.id.widget_play,
                    servicePending(context, RadioService.ACTION_TOGGLE, 11));
            views.setOnClickPendingIntent(R.id.widget_next,
                    servicePending(context, RadioService.ACTION_NEXT, 12));
            views.setOnClickPendingIntent(R.id.widget_prev,
                    servicePending(context, RadioService.ACTION_PREV, 13));
            Intent open = new Intent(context, MainActivity.class);
            views.setOnClickPendingIntent(R.id.widget_station,
                    PendingIntent.getActivity(context, 14, open,
                            PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE));
            mgr.updateAppWidget(id, views);
        }
    }

    private PendingIntent servicePending(Context context, String action, int code) {
        Intent i = new Intent(context, RadioService.class).setAction(action);
        return PendingIntent.getForegroundService(context, code, i,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
    }
}
