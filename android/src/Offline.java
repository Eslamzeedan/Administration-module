package com.eupegypt.administration.stage;

import android.app.*;
import android.app.job.*;
import android.content.*;
import java.io.*;
import java.nio.file.Files;
import java.nio.file.StandardCopyOption;
import java.util.*;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.ReentrantLock;
import org.json.*;

/**
 * Runner work without a connection: a copy of the open errands, and the steps waiting to be sent.
 * Everything stays in the app's private files. A step belongs to one server and one account, survives
 * signing out, and is sent only for that account. The server accepts a repeated step without repeating it.
 */
final class Offline {
    static final int JOB=6148;
    private static final String API="eup_administration.mobile_execution.";
    private static final ReentrantLock sending=new ReentrantLock();

    /** No answer from the server, as opposed to a refusal or an untrusted certificate. */
    static boolean unreachable(Throwable e){
        return e instanceof IOException&&!(e instanceof Trust.Rejected)&&(!(e instanceof Api.Refused)||temporary((Api.Refused)e));
    }
    private static boolean temporary(Api.Refused e){return e.status<400||e.status>=500||e.status==408||e.status==429;}

    // ---- Private files ----

    private static File folder(Context c){File f=new File(c.getFilesDir(),"unsent");f.mkdirs();return f;}
    private static void write(File target,byte[] data)throws IOException{
        File part=new File(target.getPath()+".part");
        try(FileOutputStream out=new FileOutputStream(part)){out.write(data);out.getFD().sync();}
        catch(IOException e){part.delete();throw new IOException(Work.t("تعذر الحفظ على الهاتف. تأكد من وجود مساحة خالية.","Could not save on the phone. Check the free storage."));}
        Files.move(part.toPath(),target.toPath(),StandardCopyOption.REPLACE_EXISTING);
    }
    private static JSONObject read(File file){
        try{return new JSONObject(new String(Files.readAllBytes(file.toPath()),"UTF-8"));}
        catch(IOException|JSONException e){return null;}
    }
    private static JSONObject owned(Context c)throws JSONException{
        synchronized(Api.class){
            return new JSONObject().put("site",Api.activeSite(c)).put("user",Api.prefs(c).getString("user",""));
        }
    }
    private static boolean mine(JSONObject row,JSONObject owner){
        return row!=null&&row.optString("site").equals(owner.optString("site"))&&row.optString("user").equals(owner.optString("user"));
    }

    // ---- Copies of what the server last said ----

    private static synchronized void keep(Context c,String file,String key,Object value){
        try{write(new File(c.getFilesDir(),file),owned(c).put("at",System.currentTimeMillis()).put(key,value).toString().getBytes("UTF-8"));}
        catch(IOException|JSONException ignored){}  // The copy is a convenience; the screen already has the answer.
    }
    private static synchronized JSONObject kept(Context c,String file){
        try{JSONObject row=read(new File(c.getFilesDir(),file));return mine(row,owned(c))?row:null;}catch(JSONException e){return null;}
    }
    static void keepAccess(Context c,JSONObject access){keep(c,"access.json","access",access);}
    static JSONObject access(Context c){JSONObject row=kept(c,"access.json");return row==null?null:row.optJSONObject("access");}
    static synchronized void forget(Context c){new File(c.getFilesDir(),"access.json").delete();new File(c.getFilesDir(),"errands.json").delete();}

    /** An older server has no such method; then no copy exists and the phone keeps working online only. */
    static void refresh(Context c)throws Exception{
        try{
            JSONObject reply=Api.method(c,API+"my_tasks",null).getJSONObject("message");
            if(reply.optBoolean("runner"))keep(c,"errands.json","tasks",reply.getJSONArray("tasks"));
        }catch(Api.Refused e){if(unreachable(e))throw e;}
    }
    static boolean available(Context c){return kept(c,"errands.json")!=null;}
    static String savedAt(Context c){
        JSONObject row=kept(c,"errands.json");
        return row==null?"":new java.text.SimpleDateFormat("yyyy-MM-dd HH:mm",Locale.US).format(new Date(row.optLong("at")));
    }
    /** Replaces one errand in the copy, or removes it once it is finished. */
    static synchronized void remember(Context c,JSONObject task){
        JSONObject row=kept(c,"errands.json");
        if(row==null)return;
        JSONArray old=row.optJSONArray("tasks"),tasks=new JSONArray();
        for(int i=0;i<old.length();i++)if(!old.optJSONObject(i).optString("name").equals(task.optString("name")))tasks.put(old.optJSONObject(i));
        String status=task.optString("status");
        if(task.optBoolean("assigned")&&(status.equals("Assigned")||status.equals("In Progress")))tasks.put(task);
        try{row.put("tasks",tasks);write(new File(c.getFilesDir(),"errands.json"),row.toString().getBytes("UTF-8"));}
        catch(IOException|JSONException ignored){}
    }
    private static JSONObject copyOf(Context c,String errand){
        JSONObject row=kept(c,"errands.json");
        JSONArray tasks=row==null?new JSONArray():row.optJSONArray("tasks");
        for(int i=0;i<tasks.length();i++)if(tasks.optJSONObject(i).optString("name").equals(errand))return tasks.optJSONObject(i);
        return null;
    }
    static JSONObject task(Context c,String errand)throws JSONException{
        JSONObject task=copyOf(c,errand);
        return task==null?null:withUnsent(c,task);
    }
    /** The same lists the server returns, from the copy and the phone's date. */
    static JSONObject list(Context c,String bucket)throws JSONException{
        JSONArray rows=new JSONArray();
        JSONObject row=kept(c,"errands.json");
        List<JSONObject> tasks=new ArrayList<>();
        for(int i=0;i<row.getJSONArray("tasks").length();i++)tasks.add(withUnsent(c,row.getJSONArray("tasks").getJSONObject(i)));
        Collections.sort(tasks,(a,b)->a.optString("due").compareTo(b.optString("due")));
        String today=java.time.LocalDate.now().toString();
        for(JSONObject task:tasks){
            String day=task.optString("due").split(" ")[0],status=task.optString("status");
            String place=status.equals("In Progress")?"active":!status.equals("Assigned")?"":day.compareTo(today)>0?"upcoming":"due";
            if(place.equals(bucket))rows.put(new JSONObject().put("name",task.getString("name")).put("purpose",task.optString("purpose"))
                .put("service_location",task.optString("location")).put("needed_by",task.optString("due")).put("overdue",day.compareTo(today)<0));
        }
        return new JSONObject().put("rows",rows).put("more",false).put("offline",true);
    }
    /** Shows the steps saved on this phone as done, up to the first one the server refused. */
    static JSONObject withUnsent(Context c,JSONObject source)throws JSONException{
        JSONObject task=new JSONObject(source.toString());
        int waiting=0;
        for(JSONObject step:steps(c)){
            if(!step.optString("errand").equals(task.optString("name")))continue;
            waiting++;
            if(!step.optString("problem").isEmpty())task.put("problem",step.optString("problem"));
            if(!task.has("problem"))apply(task,step);
        }
        return task.put("unsent",waiting);
    }
    private static void apply(JSONObject task,JSONObject step)throws JSONException{
        switch(step.optString("action")){
            case "start":if("Assigned".equals(task.optString("status")))task.put("status","In Progress");break;
            case "ride":
                // The server may already have this ride although its answer never arrived.
                JSONArray receipts=task.optJSONArray("receipts");
                if(receipts==null)receipts=new JSONArray();
                String receipt=step.optString("receipt");
                for(int i=0;i<receipts.length();i++)if(receipts.optString(i).equals(receipt))return;
                task.put("receipts",receipts.put(receipt));
                double fare=0;
                try{fare=Double.parseDouble(step.getJSONObject("fields").optString("fare"));}catch(NumberFormatException ignored){}
                task.put("rides",task.optInt("rides")+1).put("total",Math.round((task.optDouble("total",0)+fare)*100)/100.0);break;
            case "complete":task.put("status","Completed");break;
        }
    }

    // ---- Steps waiting to be sent ----

    static synchronized List<JSONObject> steps(Context c)throws JSONException{
        List<JSONObject> found=new ArrayList<>();
        JSONObject owner=owned(c);
        String[] names=folder(c).list((dir,name)->name.endsWith(".json"));
        if(names==null)return found;
        Arrays.sort(names);  // The name starts with the time, so an errand's steps keep their order.
        for(String name:names){JSONObject step=read(new File(folder(c),name));if(mine(step,owner))found.add(step);}
        return found;
    }
    static int count(Context c){try{return steps(c).size();}catch(JSONException e){return 0;}}
    /** The reference under which the server records a ride with this receipt. */
    private static String reference(byte[] image)throws java.security.NoSuchAlgorithmException{
        StringBuilder text=new StringBuilder("MOB-");
        for(byte b:java.security.MessageDigest.getInstance("SHA-256").digest(image))text.append(String.format(Locale.US,"%02x",b));
        return text.toString();
    }
    private static synchronized String add(Context c,String errand,String action,JSONObject fields,byte[] image)throws Exception{
        long now=System.currentTimeMillis();
        String id=String.format(Locale.US,"%015d-%s",now,UUID.randomUUID());
        if(image!=null)write(new File(folder(c),id+".img"),image);
        write(new File(folder(c),id+".json"),owned(c).put("receipt",image==null?"":reference(image)).put("id",id).put("errand",errand).put("action",action)
            .put("fields",fields).put("created",now).put("problem","").toString().getBytes("UTF-8"));
        return id;
    }
    static synchronized void remove(Context c,String id){new File(folder(c),id+".json").delete();new File(folder(c),id+".img").delete();}
    static synchronized void problem(Context c,JSONObject step,String text)throws Exception{
        File file=new File(folder(c),step.getString("id")+".json");
        if(file.exists())write(file,step.put("problem",text).toString().getBytes("UTF-8"));
    }

    /** Saves the step first, then tries to send it. Returns true once the server has it. */
    static boolean submit(Context c,String errand,String action,JSONObject fields,byte[] image)throws Exception{
        String id=add(c,errand,action,fields,image);
        try{flush(c,id);}
        catch(Trust.Rejected e){remove(c,id);throw e;}  // The certificate question repeats the whole step.
        catch(Exception e){if(!unreachable(e)&&!(e instanceof JSONException)&&!(e instanceof SignedOut))throw e;}
        boolean sent=!new File(folder(c),id+".json").exists();
        if(!sent)schedule(c);
        return sent;
    }

    static final class SignedOut extends Exception{}

    /** Sends everything that is waiting. A refusal holds back only the later steps of the same errand. */
    static void flush(Context c,String current)throws Exception{
        if(!sending.tryLock(current==null?0:20,TimeUnit.SECONDS))return;  // Another sender is already at work.
        try{
            Set<String> held=new HashSet<>();
            for(JSONObject step:steps(c)){
                String errand=step.getString("errand");
                if(!step.optString("problem").isEmpty())held.add(errand);
                if(held.contains(errand))continue;
                if(Thread.currentThread().isInterrupted())return;
                try{send(c,step);}
                catch(Api.Refused e){
                    if(unreachable(e))throw e;
                    if(step.getString("id").equals(current)){remove(c,current);throw e;}  // The form is still open for a correction.
                    problem(c,step,e.getMessage());held.add(errand);tell(c,errand);
                    continue;
                }
                JSONObject task=copyOf(c,errand);
                if(task!=null){apply(task,step);remember(c,task);}
                remove(c,step.getString("id"));
            }
        }finally{sending.unlock();}
    }
    private static void send(Context c,JSONObject step)throws Exception{
        String site,session,user;
        synchronized(Api.class){site=Api.activeSite(c);session=Api.sid(c);user=Api.prefs(c).getString("user","");}
        if(session.isEmpty()||!step.optString("user").equals(user)||!step.optString("site").equals(site))throw new SignedOut();
        String action=step.getString("action");
        JSONObject body=new JSONObject(step.getJSONObject("fields").toString()).put("name",step.getString("errand"))
            .put("age_seconds",Math.max(0,(System.currentTimeMillis()-step.getLong("created"))/1000));
        if(!action.equals("start")){
            File image=new File(folder(c),step.getString("id")+".img");
            if(!image.exists())throw new Api.Refused(417,Work.t("الصورة المحفوظة غير موجودة. احذف الخطوة وسجلها من جديد.","The saved image is missing. Delete this step and record it again."));
            body.put("action",action).put("image",android.util.Base64.encodeToString(Files.readAllBytes(image.toPath()),android.util.Base64.NO_WRAP));
        }
        try{Api.fetch(site,session,"/api/method/"+API+(action.equals("start")?"start":"evidence"),body,null);}
        catch(Api.Refused e){
            // An ended session is refused with the same code as a missing permission.
            if(e.status==401||e.status==403&&!user.equals(account(site,session)))throw new SignedOut();
            throw e;
        }
    }
    private static String account(String site,String session)throws Exception{
        try{return Api.fetch(site,session,"/api/method/frappe.auth.get_logged_user",null,null).optString("message");}
        catch(Api.Refused e){if(unreachable(e))throw e;return "";}
    }
    private static void tell(Context c,String errand){
        NotificationManager n=c.getSystemService(NotificationManager.class);
        Alerts.ensureChannel(c);
        Intent open=new Intent(c,Home.class).putExtra("unsent",true).addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP);
        n.notify(53,new Notification.Builder(c,"workflow").setSmallIcon(R.drawable.ic_box)
            .setContentTitle(Work.t("خطوة محفوظة لم يقبلها السيرفر","The server refused a saved step")).setContentText(errand)
            .setVisibility(Notification.VISIBILITY_PRIVATE).setAutoCancel(true)
            .setContentIntent(PendingIntent.getActivity(c,53,open,PendingIntent.FLAG_UPDATE_CURRENT|PendingIntent.FLAG_IMMUTABLE)).build());
    }

    /**
     * Runs when any network returns. The company server may still be out of reach on that network,
     * so the 15-minute notice check and the open app try again as well.
     */
    static void schedule(Context c){
        c.getSystemService(JobScheduler.class).schedule(Alerts.onAnyNetwork(new JobInfo.Builder(JOB,new ComponentName(c,Sender.class)))
            .setPersisted(true)
            .setBackoffCriteria(60_000L,JobInfo.BACKOFF_POLICY_LINEAR).build());
    }
    static void resume(Context c){if(count(c)>0)schedule(c);}

    public static final class Sender extends JobService{
        private volatile Thread worker;
        @Override public boolean onStartJob(JobParameters p){
            worker=new Thread(()->{
                boolean again=false;
                try{flush(this,null);}catch(SignedOut e){}catch(Exception e){again=true;}
                if(!Thread.currentThread().isInterrupted())jobFinished(p,again);
            });
            worker.start();return true;
        }
        @Override public boolean onStopJob(JobParameters p){if(worker!=null)worker.interrupt();return true;}
    }
}
