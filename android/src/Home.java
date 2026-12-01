package com.eupegypt.administration.stage;
import android.app.*;
import android.app.job.JobScheduler;
import android.content.*;
import android.content.res.ColorStateList;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.os.*;
import android.text.*;
import android.view.*;
import android.widget.*;
import org.json.*;
import java.util.concurrent.*;

public class Home extends Activity {
    final int ink=0xff20262c,red=0xffbc2c23,muted=0xff58616a,paper=0xfff5f6f7;
    final Execution execution=new Execution(this);
    protected void onActivityResult(int request,int result,Intent data){super.onActivityResult(request,result,data);execution.result(request,result,data);}
    final ExecutorService io=Executors.newSingleThreadExecutor();
    LinearLayout root,body,nav; int page,version; boolean busy;
    protected void attachBaseContext(Context base){super.attachBaseContext(Lang.wrap(base));}
    public void onCreate(Bundle b){super.onCreate(b);getWindow().setStatusBarColor(ink);open(getIntent());}
    protected void onNewIntent(Intent i){super.onNewIntent(i);setIntent(i);open(i);}
    void open(Intent i){if(Api.prefs(this).contains("token")){Alerts.enable(this);
        String errand=i.getStringExtra("assigned_errand");
        if(errand!=null && Api.activeSite(this).equals(i.getStringExtra("site")) &&
                Api.prefs(this).getString("user","").equals(i.getStringExtra("user"))){
            page=12;execution.open(Work.ERRAND,errand);
        }else show(i.getBooleanExtra("inbox",false)?3:0);}else login();}
    public void onDestroy(){execution.clear();super.onDestroy();io.shutdownNow();}
    int dp(int n){return Math.round(getResources().getDisplayMetrics().density*n);}
    LinearLayout col(){LinearLayout x=new LinearLayout(this);x.setOrientation(1);return x;}
    void pad(View v,int n){v.setPadding(dp(n),dp(n),dp(n),dp(n));}
    void gap(LinearLayout x,int h){x.addView(new View(this),1,dp(h));}
    GradientDrawable bg(int color,int radius){GradientDrawable g=new GradientDrawable();g.setColor(color);g.setCornerRadius(dp(radius));return g;}
    GradientDrawable panel(){GradientDrawable g=bg(-1,14);g.setStroke(dp(1),0xffe0e4e7);return g;}
    ImageView icon(int resource,int color){ImageView v=new ImageView(this);v.setImageResource(resource);v.setColorFilter(color);v.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_NO);return v;}
    void action(View view,String title,Runnable run){view.setContentDescription(title);view.setFocusable(true);
        view.setForeground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x197a322f),null,bg(-1,12)));
        view.setOnClickListener(v->{if(!busy)run.run();});}
    TextView label(LinearLayout x,String s,int size,int color,boolean bold){
        TextView v=new TextView(this);v.setText(s);v.setTextSize(size);v.setTextColor(color);v.setGravity(Gravity.START);
        if(bold)v.setTypeface(Typeface.create("sans-serif-medium",Typeface.BOLD));x.addView(v);return v;
    }
    Button button(LinearLayout x,String title,Runnable run,boolean primary){
        Button b=new Button(this);b.setText(title);b.setAllCaps(false);b.setTextColor(primary?-1:ink);
        b.setStateListAnimator(null);b.setTypeface(Typeface.create("sans-serif-medium",Typeface.NORMAL));b.setTextSize(15);b.setMinimumHeight(dp(48));b.setMinHeight(dp(48));
        b.setPadding(dp(16),dp(6),dp(16),dp(6));b.setBackgroundTintList(null);
        b.setBackground(new android.graphics.drawable.RippleDrawable(ColorStateList.valueOf(0x25000000),primary?bg(red,12):panel(),null));
        b.setOnClickListener(v->{if(!busy)run.run();});LinearLayout.LayoutParams p=new LinearLayout.LayoutParams(-1,-2);p.bottomMargin=dp(6);x.addView(b,p);return b;
    }
    LinearLayout card(){LinearLayout c=col();c.setBackground(panel());pad(c,16);body.addView(c);gap(body,10);return c;}
    void frame(String title,boolean tabs){
        version++;busy=false;root=col();root.setLayoutDirection(Lang.direction());root.setBackgroundColor(paper);setContentView(root);
        LinearLayout head=new LinearLayout(this);head.setGravity(Gravity.CENTER_VERTICAL);head.setBackgroundColor(-1);head.setPadding(dp(16),dp(6),dp(16),dp(6));root.addView(head);
        ImageView mark=new ImageView(this);mark.setImageResource(R.drawable.logo);mark.setContentDescription("EuP Egypt");head.addView(mark,dp(49),dp(38));
        View rule=new View(this);rule.setBackgroundColor(0xffd9dcdf);LinearLayout.LayoutParams rp=new LinearLayout.LayoutParams(dp(1),dp(25));rp.setMargins(dp(10),0,dp(10),0);head.addView(rule,rp);
        TextView company=label(head,Lang.s(R.string.ui_administration),16,ink,true);company.setLayoutParams(new LinearLayout.LayoutParams(0,-2,1));
        if(page==0||!tabs){
            TextView language=label(head,Lang.arabic()?"English":"العربية",14,red,true);
            language.setGravity(Gravity.CENTER);language.setMinHeight(dp(48));language.setMinWidth(dp(54));
            action(language,Lang.arabic()?"Switch to English":"التبديل إلى العربية",()->{Lang.toggle();recreate();});
        }
        if(tabs){ImageView account=icon(R.drawable.ic_user,ink);account.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);pad(account,12);head.addView(account,dp(48),dp(48));
            action(account,Lang.s(R.string.ui_account),()->new AlertDialog.Builder(this).setTitle(Lang.s(R.string.ui_employee_account)).setMessage(Api.prefs(this).getString("user","")+"\n"+Api.activeSite(this)).setNegativeButton(Lang.s(R.string.ui_back),null).setPositiveButton(Lang.s(R.string.ui_sign_out),(d,w)->logout()).show());}
        ScrollView scroll=new ScrollView(this);root.addView(scroll,new LinearLayout.LayoutParams(-1,0,1));body=col();pad(body,20);scroll.addView(body);
        if(page!=0||!tabs){label(body,title,25,ink,true);gap(body,14);}
        if(tabs){nav=new LinearLayout(this);nav.setBackgroundColor(-1);root.addView(nav);
            String[] names={Lang.s(R.string.ui_home),Lang.s(R.string.ui_trips),Lang.s(R.string.ui_services),Lang.s(R.string.ui_alerts)};for(int i=0;i<names.length;i++){final int ix=i;
                boolean selected=i==(page>3?2:page);int color=selected?red:muted;
                LinearLayout tab=col();tab.setGravity(Gravity.CENTER);nav.addView(tab,new LinearLayout.LayoutParams(0,-2,1));tab.setMinimumHeight(dp(60));
                int[] glyphs={R.drawable.ic_home,R.drawable.ic_car,R.drawable.ic_grid,R.drawable.ic_bell};
                ImageView glyph=icon(glyphs[i],color);glyph.setPadding(dp(9),dp(3),dp(9),dp(3));if(selected)glyph.setBackground(bg(0xffffece9,12));tab.addView(glyph,dp(44),dp(26));
                TextView t=label(tab,names[i],12,color,selected);t.setGravity(Gravity.CENTER);
                tab.setSelected(selected);action(tab,names[i],()->show(ix));}}
    }
    EditText field(LinearLayout c,String hint,int type){EditText e=new EditText(this);e.setSingleLine();e.setHint(hint);e.setHintTextColor(muted);e.setTextColor(ink);e.setTextSize(16);e.setInputType(type);
        e.setMinimumHeight(dp(50));e.setPadding(dp(14),dp(8),dp(14),dp(8));e.setBackground(panel());
        e.setOnFocusChangeListener((v,focused)->{GradientDrawable g=panel();if(focused)g.setStroke(dp(2),red);v.setBackground(g);});c.addView(e);gap(c,9);return e;}
    interface Task{Object run()throws Exception;} interface Done{void done(Object o)throws Exception;}
    void call(Task task,Done done){if(busy)return;busy=true;int generation=version;ProgressBar spin=new ProgressBar(this);body.addView(spin,dp(32),dp(32));
        io.execute(()->{try{Object result=task.run();runOnUiThread(()->{if(isDestroyed()||generation!=version)return;busy=false;body.removeView(spin);try{done.done(result);}catch(Exception e){error(e);}});}
        catch(Exception e){runOnUiThread(()->{if(isDestroyed()||generation!=version)return;busy=false;body.removeView(spin);error(e);});}});}
    void error(Exception e){String m=e.getMessage();new AlertDialog.Builder(this).setTitle(Lang.s(R.string.ui_could_not_complete_the_action)).setMessage(m!=null&&(m.matches("(?s).*?[ء-ي].*")||!(e instanceof java.io.IOException)||e.getClass()==java.io.IOException.class)?m:Lang.s(R.string.ui_check_your_company_network_connection_and_try_again)).setPositiveButton(Lang.s(R.string.ui_ok),null).show();}
    void login(){page=-1;frame(Lang.s(R.string.ui_sign_in),false);LinearLayout c=card();
        label(c,Lang.s(R.string.ui_eup_egypt_account),20,ink,true);label(c,Work.t("عنوان السيستم","System address"),15,muted,false);gap(c,14);
        EditText server=field(c,"https://erp.example.com",android.text.InputType.TYPE_CLASS_TEXT | android.text.InputType.TYPE_TEXT_VARIATION_URI);
        server.setTextDirection(View.TEXT_DIRECTION_LTR);server.setText(Api.lastSite(this));
        EditText user=field(c,Lang.s(R.string.ui_email_address),33),pwd=field(c,Lang.s(R.string.ui_password),129);
        button(c,Lang.s(R.string.ui_log_in),()->{final String site;try{site=Api.address(server.getText().toString());}catch(IllegalArgumentException e){server.setError(e.getMessage());server.requestFocus();return;}String u=user.getText().toString().trim(),p=pwd.getText().toString();if(u.isEmpty()||p.isEmpty()){pwd.setError(Lang.s(R.string.ui_enter_your_account_details));return;}
            call(()->{Api.login(this,site,u,p);return null;},o->{Alerts.enable(this);show(0);if(Build.VERSION.SDK_INT>=33&&checkSelfPermission("android.permission.POST_NOTIFICATIONS")!=0)requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"},7);});},true);}
    void logout(){String user=Api.prefs(this).getString("user","");String site=Api.activeSite(this);getSharedPreferences("connection",0).edit().putString("address",site).apply();try{String session=Api.sid(this);io.execute(()->{try{Api.fetch(site,session,"/api/method/logout",new JSONObject(),null);}catch(Exception ignored){}});}catch(Exception ignored){}
        android.webkit.CookieManager.getInstance().removeAllCookies(null);
        android.webkit.WebStorage.getInstance().deleteAllData();
        getSystemService(JobScheduler.class).cancel(Alerts.JOB);synchronized(Alerts.class){Api.prefs(this).edit().clear().commit();getSystemService(NotificationManager.class).cancelAll();}login();}
    void show(int which){page=which;
        if(which==0)new Dashboard(this).show();
        if(which==1)trips(false,0);if(which==2)new Catalog(this).show();if(which==3)inbox();if(which==4)new Errands(this).list(0);if(which==5)services();if(which==6)new ErrandApprovals(this).list(0);
        if(which>=7&&which<=9)new Work(this).queue(new String[]{"pending","mine","today"}[which-7],0);
        if(which==12)new RunnerTasks(this).show("due",0);
        if(which==10)new Rooms(this).search();if(which==11)new Supplies(this).create();}
    String val(JSONObject r,String k){return r.isNull(k)?"":r.optString(k);}
    void trips(boolean driver,int offset){frame(driver?Lang.s(R.string.ui_driver_trips):Lang.s(R.string.ui_my_trips),true);call(()->Api.method(this,Api.TRIPS+"home?view="+(driver?"driver":"mine")+"&start="+offset,null).getJSONObject("message"),o->{
        JSONObject result=(JSONObject)o;if(result.optBoolean("can_create"))button(body,Lang.s(R.string.ui_request_a_trip),this::newTrip,true);
        if(result.optBoolean("is_driver"))button(body,driver?Lang.s(R.string.ui_my_requests):Lang.s(R.string.ui_view_driver_trips),()->trips(!driver,0),false);
        JSONArray rows=result.getJSONArray("trips");if(rows.length()==0)label(card(),Lang.s(R.string.ui_no_trips_on_this_page),16,muted,false);
        for(int i=0;i<rows.length();i++){JSONObject r=rows.getJSONObject(i);LinearLayout c=card();label(c,val(r,"name")+"  ·  "+val(r,"status"),14,red,true);
            label(c,val(r,"origin")+(Lang.arabic()?"  ←  ":"  →  ")+val(r,"destination"),19,ink,true);label(c,val(r,"planned_start")+"  "+val(r,"driver_name"),15,muted,false);label(c,val(r,"purpose"),15,ink,false);
            driveButtons(c,r,()->trips(driver,offset));}
        if(offset>0)button(body,Lang.s(R.string.ui_previous),()->trips(driver,offset-20),false);if(result.optBoolean("has_more"))button(body,Lang.s(R.string.ui_next),()->trips(driver,offset+20),false);});}
    void driveButtons(LinearLayout c,JSONObject r,Runnable refresh)throws org.json.JSONException{
            if(r.optBoolean("operate")){
                if("Assigned".equals(val(r,"status")))button(c,Lang.s(R.string.ui_start_trip),()->meter(r,true,refresh),true);
                if("In Progress".equals(val(r,"status"))){
                    if(!val(r,"next_stop").isEmpty())button(c,"arrive".equals(val(r,"next_event"))?Lang.s(R.string.ui_arrive_at_stop):Lang.s(R.string.ui_depart_stop),()->tripAction(r,"trip_stops.mark_stop",refresh),false);
                    else if(r.getJSONArray("stops").length()==0&&val(r,"destination_arrived_at").isEmpty())button(c,Lang.s(R.string.ui_arrive_at_destination),()->tripAction(r,"trip_stops.arrive_destination",refresh),false);
                    if(r.optBoolean("can_end"))button(c,Lang.s(R.string.ui_end_trip),()->meter(r,false,refresh),true);
                }
            }
    }
    void tripAction(JSONObject r,String method,Runnable refresh){
        call(()->{JSONObject args=new JSONObject().put("name",r.getString("name"));
            if(method.endsWith("mark_stop"))args.put("stop_name",r.getString("next_stop")).put("event",r.getString("next_event"));
            return Api.method(this,"eup_administration."+method,args);},o->refresh.run());
    }
    void meter(JSONObject r,boolean start,Runnable refresh){
        String title=start?Lang.s(R.string.ui_start_trip):Lang.s(R.string.ui_end_trip);frame(title,true);LinearLayout c=card();label(c,val(r,"name"),18,ink,true);
        EditText reading=field(c,Lang.s(R.string.ui_odometer_reading_km),8194),reason=start?field(c,Lang.s(R.string.ui_reason_for_any_odometer_difference),1):null;
        button(c,title,()->{String km=reading.getText().toString(),note=start?reason.getText().toString():"";
            if(km.isEmpty()){reading.setError(Lang.s(R.string.ui_enter_the_odometer_reading));return;}
            call(()->{JSONObject args=new JSONObject().put("name",r.getString("name")).put("odometer",km);
                if(start)args.put("gap_reason",note);
                return Api.method(this,"eup_administration.services."+(start?"start_trip":"end_trip"),args);},o->refresh.run());},true);
    }
    void newTrip(){frame(Lang.s(R.string.ui_trip_request),true);LinearLayout c=card();EditText origin=field(c,Lang.s(R.string.ui_departure_location),1),dest=field(c,Lang.s(R.string.ui_destination),1),purpose=field(c,Lang.s(R.string.ui_trip_purpose),1);
        String[] dates={"",""};dateButton(c,Lang.s(R.string.ui_departure_time),dates,0);dateButton(c,Lang.s(R.string.ui_return_time),dates,1);
        button(c,Lang.s(R.string.ui_submit_request),()->{if(origin.length()==0||dest.length()==0||purpose.length()==0||dates[0].isEmpty()||dates[1].compareTo(dates[0])<=0){error(new Exception(Lang.s(R.string.ui_complete_the_trip_details_and_choose_a_return_after_departure)));return;}
            String a=origin.getText().toString(),b=dest.getText().toString(),p=purpose.getText().toString();
            call(()->Api.method(this,Work.API+"request_car",new JSONObject().put("values",new JSONObject().put("origin",a).put("destination",b).put("purpose",p).put("planned_start",dates[0]).put("planned_end",dates[1]).put("passenger_count",1))),o->show(8));},true);}
    void dateButton(LinearLayout c,String title,String[] dates,int ix){
        Button b=button(c,dates[ix].isEmpty()?title:title+" · "+dates[ix],()->{},false);
        b.setOnClickListener(v->{
            java.time.LocalDateTime current=dates[ix].isEmpty()?java.time.LocalDate.now().atTime(9,0):java.time.LocalDateTime.parse(dates[ix].replace(' ','T'));
            new DatePickerDialog(this,(d,y,m,day)->new TimePickerDialog(this,(t,h,min)->{
                dates[ix]=String.format(java.util.Locale.US,"%04d-%02d-%02d %02d:%02d:00",y,m+1,day,h,min);
                b.setText(title+" · "+dates[ix]);
            },current.getHour(),current.getMinute(),true).show(),current.getYear(),current.getMonthValue()-1,current.getDayOfMonth()).show();
        });
    }
    void services(){frame(Lang.s(R.string.ui_employee_services),true);call(()->Api.method(this,"eup_administration.v4.portal.home",null).getJSONObject("message"),o->{
        JSONObject data=(JSONObject)o;JSONArray policies=data.getJSONArray("policies");for(int i=0;i<policies.length();i++){JSONObject p=policies.getJSONObject(i);String type=val(p,"target_doctype");
            if("ADM Facility Ticket".equals(type))button(body,Lang.s(R.string.ui_facility_ticket_prefix)+val(p,"policy_title"),()->facility(val(p,"name")),true);
            if("ADM Parcel".equals(type)||"ADM Equipment Booking".equals(type))button(body,("ADM Parcel".equals(type)?Lang.s(R.string.ui_register_parcel):Lang.s(R.string.ui_book_equipment))+" · "+val(p,"policy_title"),()->serviceForm(type,val(p,"name"),data.optJSONArray("equipment")),true);}
        JSONArray records=data.getJSONArray("records");if(records.length()==0)label(card(),Lang.s(R.string.ui_no_requests_in_this_period),16,muted,false);
        for(int i=0;i<records.length();i++){JSONObject r=records.getJSONObject(i);LinearLayout c=card();label(c,val(r,"subject"),18,ink,true);label(c,val(r,"name")+" · "+val(r,"workflow_state"),15,red,false);}});}
    void facility(String policy){frame(Lang.s(R.string.ui_facility_ticket),true);LinearLayout c=card();EditText title=field(c,Lang.s(R.string.ui_ticket_subject),1),desc=field(c,Lang.s(R.string.ui_details),1),loc=field(c,Lang.s(R.string.ui_location),1);
        button(c,Lang.s(R.string.ui_submit_ticket),()->{if(title.length()==0||desc.length()==0||loc.length()==0){error(new Exception(Lang.s(R.string.ui_complete_the_ticket_details)));return;}String t=title.getText().toString(),d=desc.getText().toString(),l=loc.getText().toString();
            call(()->Api.method(this,"eup_administration.v4.portal.create_request",new JSONObject().put("doctype","ADM Facility Ticket").put("policy_name",policy).put("values",new JSONObject().put("subject",t).put("description",d).put("location",l))),o->show(2));},true);}
    void serviceForm(String type,String policy,JSONArray equipment){
        boolean parcel=type.equals("ADM Parcel");frame(parcel?Lang.s(R.string.ui_register_parcel):Lang.s(R.string.ui_book_equipment),true);LinearLayout c=card();EditText subject=field(c,Lang.s(R.string.ui_subject),1);
        EditText tracking=parcel?field(c,Lang.s(R.string.ui_tracking_number),1):null,sender=parcel?field(c,Lang.s(R.string.ui_sender),1):null,recipient=parcel?field(c,Lang.s(R.string.ui_recipient_account),33):null;
        Spinner picker=new Spinner(this);java.util.ArrayList<String> names=new java.util.ArrayList<>(),ids=new java.util.ArrayList<>();String[] dates={"",""};
        if(!parcel){if(equipment!=null)for(int i=0;i<equipment.length();i++){JSONObject item=equipment.optJSONObject(i);ids.add(val(item,"name"));names.add(val(item,"equipment_name"));}
            if(ids.isEmpty()){label(c,Lang.s(R.string.ui_no_equipment_available_to_book),16,muted,false);return;}
            picker.setAdapter(new ArrayAdapter<String>(this,android.R.layout.simple_spinner_dropdown_item,names));c.addView(picker);
            dateButton(c,Lang.s(R.string.ui_booking_start),dates,0);dateButton(c,Lang.s(R.string.ui_booking_end),dates,1);}
        button(c,Lang.s(R.string.ui_submit_request),()->{try{JSONObject values=new JSONObject().put("subject",subject.getText().toString());
            if(subject.length()==0||(parcel&&(tracking.length()==0||sender.length()==0||recipient.length()==0))||(!parcel&&(dates[0].isEmpty()||dates[1].compareTo(dates[0])<=0))){error(new Exception(Lang.s(R.string.ui_check_the_required_fields_and_booking_dates)));return;}
            if(parcel)values.put("tracking_number",tracking.getText().toString()).put("sender",sender.getText().toString()).put("recipient",recipient.getText().toString());
            else values.put("equipment",ids.get(picker.getSelectedItemPosition())).put("starts_at",dates[0]).put("ends_at",dates[1]);
            call(()->Api.method(this,"eup_administration.v4.portal.create_request",new JSONObject().put("doctype",type).put("policy_name",policy).put("values",values)),o->show(2));
        }catch(Exception e){error(e);}},true);
    }
    void inbox(){frame(Lang.s(R.string.ui_notification_inbox),true);call(()->{String s=Api.sid(this);JSONArray rows=Api.inbox(this,s,Api.prefs(this).getString("user",""));Alerts.sync(this,s,rows);return rows;},o->{
        JSONArray rows=(JSONArray)o;if(rows.length()==0)label(card(),Lang.s(R.string.ui_you_have_no_notifications),16,muted,false);
        for(int i=0;i<rows.length();i++){JSONObject r=rows.getJSONObject(i);LinearLayout c=card();label(c,r.optInt("read")==0?Lang.s(R.string.ui_new):Lang.s(R.string.ui_read),14,red,true);
            label(c,Lang.systemLabel(android.text.Html.fromHtml(val(r,"subject"),0).toString()),18,ink,true);label(c,val(r,"document_name")+"   "+val(r,"creation").split("\\.")[0],14,muted,false);
            String kind=val(r,"document_type"),name=val(r,"document_name");
            if(kind.equals(Work.TRIP)||kind.equals(Work.ERRAND)||kind.equals(Work.SUPPLY))button(c,Work.t("فتح الطلب","Open request"),()->call(()->Api.method(this,"frappe.desk.doctype.notification_log.notification_log.mark_as_read",new JSONObject().put("docname",val(r,"name"))),ignored->{if(Alerts.assignment(r))execution.open(kind,name);else new Work(this).detail(kind,name);}),false);
        }});}
    @Override public void onBackPressed(){if(busy)return;if(page>0)show(0);else super.onBackPressed();}
}
