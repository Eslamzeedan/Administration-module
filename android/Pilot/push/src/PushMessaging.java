package com.eupegypt.administration.pilot;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import com.google.firebase.messaging.FirebaseMessaging;
import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;
import org.json.JSONObject;
import java.util.UUID;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;

public final class PushMessaging extends FirebaseMessagingService {
    private static final ExecutorService registry = Executors.newSingleThreadExecutor();

    public static void refresh(Context context) {
        Context app = context.getApplicationContext();
        FirebaseMessaging.getInstance().getToken().addOnSuccessListener(token -> register(app, token));
    }

    private static void register(Context context, String token) {
        registry.execute(() -> {
            try {
                String site, session, binding;
                synchronized (Api.class) {
                    session = Api.sid(context);
                    if (session.isEmpty()) return;
                    site = Api.activeSite(context);
                    binding = Api.prefs(context).getString("push_binding", "");
                    if (binding.isEmpty()) {
                        binding = UUID.randomUUID().toString().replace("-", "");
                        Api.prefs(context).edit().putString("push_binding", binding).commit();
                    }
                }
                JSONObject payload = new JSONObject().put("token", token).put("binding", binding);
                Api.fetch(site, session, "/api/method/eup_administration.mobile_push.register", payload, null);
                synchronized (Api.class) {
                    if (binding.equals(Api.prefs(context).getString("push_binding", ""))) return;
                }
                // Logout can race with the registration request.
                Api.fetch(site, session, "/api/method/eup_administration.mobile_push.unregister",
                        new JSONObject().put("binding", binding), null);
            } catch (Exception ignored) {
                // The next foreground launch retries registration. Keep credentials out of logs.
            }
        });
    }

    @Override public void onNewToken(String token) {
        register(getApplicationContext(), token);
    }

    @Override public void onMessageReceived(RemoteMessage message) {
        Context context = Lang.wrap(this);
        synchronized (Alerts.class) {
            String binding = Api.prefs(context).getString("push_binding", "");
            if (binding.isEmpty() || !binding.equals(message.getData().get("binding"))
                    || !"administration_notice".equals(message.getData().get("kind"))
                    || !Api.prefs(context).contains("token")) return;

            Alerts.ensureChannel(context);
            NotificationManager notifications = context.getSystemService(NotificationManager.class);
            if (!notifications.areNotificationsEnabled()) return;
            Intent inbox = new Intent(context, Home.class).putExtra("inbox", true)
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            PendingIntent open = PendingIntent.getActivity(context, 0, inbox,
                    PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
            notifications.notify(51, new Notification.Builder(context, "workflow")
                    .setSmallIcon(android.R.drawable.ic_dialog_email)
                    .setContentTitle(Lang.s(R.string.ui_eup_egypt_administration))
                    .setContentText(Work.t("عندك إشعار إداري جديد", "You have a new administration notice"))
                    .setVisibility(Notification.VISIBILITY_PRIVATE)
                    .setOnlyAlertOnce(true).setAutoCancel(true).setContentIntent(open).build());
        }
    }
}
