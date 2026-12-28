package com.eupegypt.administration.pilot;
import android.app.*;
import android.app.job.*;
import android.content.*;
import android.net.*;
import android.os.Build;
import org.json.*;

public class Alerts extends JobService {
    static final int JOB=6147;
    static void ensureChannel(Context c){
        NotificationManager n=c.getSystemService(NotificationManager.class);
        n.createNotificationChannel(new NotificationChannel("workflow",Lang.s(R.string.ui_administration_alerts),NotificationManager.IMPORTANCE_DEFAULT));
    }
    static void enable(Context c){
        ensureChannel(c);
        try {
            Class.forName(c.getPackageName()+".PushMessaging")
                    .getMethod("refresh", Context.class).invoke(null,c);
        } catch (ReflectiveOperationException ignored) {
            // The offline build can run without Firebase.
        }
        c.getSystemService(JobScheduler.class).schedule(onAnyNetwork(new JobInfo.Builder(JOB,new ComponentName(c,Alerts.class)))
            .setPeriodic(15*60*1000L).setPersisted(true).build());
    }
    /**
     * NETWORK_TYPE_ANY waits for a network that Android has checked against the internet, so a job would
     * never run on a company Wi-Fi without internet access, where the server itself is reachable.
     */
    static JobInfo.Builder onAnyNetwork(JobInfo.Builder job){
        if(Build.VERSION.SDK_INT<28)return job.setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY);
        return job.setRequiredNetwork(new NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
            .removeCapability(NetworkCapabilities.NET_CAPABILITY_NOT_VPN).build());
    }
    static boolean assignment(JSONObject row){
        return Work.ERRAND.equals(row.optString("document_type")) &&
            "تم إسناد مشوار مندوب إليك".equals(row.optString("subject")) && !row.optString("document_name").isEmpty();
    }
    static synchronized void sync(Context c,String session,JSONArray rows)throws Exception{
        if(session.isEmpty()||!session.equals(Api.sid(c))||rows.length()==0)return;
        NotificationManager n=c.getSystemService(NotificationManager.class);
        if(!n.areNotificationsEnabled()||n.getNotificationChannel("workflow")==null||n.getNotificationChannel("workflow").getImportance()==0)return;
        String last=Api.prefs(c).getString("latest","");
        String newest=rows.getJSONObject(0).getString("name");
        int count=0;
        for(int i=0;i<rows.length();i++){
            JSONObject r=rows.getJSONObject(i);if(last.equals(r.getString("name")))break;
            if(r.optInt("read")!=0)continue;
            if(assignment(r)){
                String name=r.getString("document_name");
                Intent task=new Intent(c,Home.class).setData(new android.net.Uri.Builder().scheme("eup").authority("assignment").appendPath(name).build())
                    .putExtra("assigned_errand",name).putExtra("site",Api.activeSite(c)).putExtra("user",Api.prefs(c).getString("user",""))
                    .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
                n.notify(name,52,new Notification.Builder(c,"workflow").setSmallIcon(R.drawable.ic_box)
                    .setContentTitle(Work.t("تم إسناد مشوار إليك","Errand assigned to you")).setContentText(name)
                    .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
                    .setContentIntent(PendingIntent.getActivity(c,0,task,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE)).build());
            }else count++;
        }
        if(count>0){
            Intent open=new Intent(c,Home.class).putExtra("inbox",true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
            n.notify(51,new Notification.Builder(c,"workflow").setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle(Lang.s(R.string.ui_eup_egypt_administration)).setContentText(Lang.s(R.string.ui_new_notifications)+count+")")
                .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
                .setContentIntent(PendingIntent.getActivity(c,0,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE)).build());
        }
        Api.prefs(c).edit().putString("latest",newest).apply();
    }
    static void refreshInbox(Context c) throws Exception {
        String user=Api.prefs(c).getString("user","");
        String session=Api.sid(c);
        if(session.isEmpty())return;
        JSONArray rows=Api.inbox(c,session,user);
        if(!Thread.currentThread().isInterrupted())sync(c,session,rows);
    }
    volatile Thread worker;
    public boolean onStartJob(JobParameters p){
        worker=new Thread(()->{boolean retry=false;try{
            String user=Api.prefs(this).getString("user",""),s=Api.sid(this);
            if(!s.isEmpty()){JSONArray rows=Api.inbox(this,s,user);if(!Thread.currentThread().isInterrupted())sync(this,s,rows);}
            // The server answered, so saved runner steps can leave now instead of waiting for their own retry.
            if(!s.isEmpty()&&!Thread.currentThread().isInterrupted())Offline.flush(this,null);
        }catch(Offline.SignedOut e){}catch(Exception e){retry=true;}if(!Thread.currentThread().isInterrupted())jobFinished(p,retry);});
        worker.start();return true;
    }
    public boolean onStopJob(JobParameters p){if(worker!=null)worker.interrupt();return true;}
}
