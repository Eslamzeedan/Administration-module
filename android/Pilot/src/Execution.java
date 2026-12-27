package com.eupegypt.administration.pilot;

import android.app.*;
import android.content.*;
import android.net.Uri;
import android.provider.MediaStore;
import android.widget.*;
import java.io.*;
import java.util.UUID;
import org.json.*;

final class Execution {
    static final String API="eup_administration.mobile_execution.";
    final Home ui;
    Uri selected,camera;
    TextView fileLabel;
    Execution(Home ui){this.ui=ui;}
    String t(String ar,String en){return Work.t(ar,en);}
    void open(String kind,String name){
        clear();
        ui.frame(Work.type(kind),true);
        ui.call(()->Api.method(ui,API+"task?kind="+Api.enc(kind)+"&name="+Api.enc(name),null).getJSONObject("message"),o->{
            JSONObject r=(JSONObject)o;LinearLayout c=ui.card();Work work=new Work(ui);
            ui.label(c,name+" · "+work.status(ui.val(r,"status")),15,ui.red,true);
            ui.label(c,ui.val(r,"purpose"),19,ui.ink,true);
            if(kind.equals(Work.TRIP)){
                ui.label(c,ui.val(r,"origin")+" / "+ui.val(r,"destination"),17,ui.ink,false);
                ui.label(c,ui.val(r,"planned_start")+" · "+ui.val(r,"vehicle"),15,ui.muted,false);
                if(r.optBoolean("operate")&&!ui.val(r,"next_stop").isEmpty()){
                    JSONArray stops=r.getJSONArray("stops");
                    for(int i=0;i<stops.length();i++){JSONObject stop=stops.getJSONObject(i);if(stop.optString("name").equals(r.optString("next_stop")))ui.label(c,t("المحطة التالية: ","Next stop: ")+stop.optString("location"),16,ui.ink,true);}
                }
                if("Completed".equals(r.optString("status")))ui.label(c,t("المسافة: ","Distance: ")+ui.val(r,"distance_km")+t(" كم"," km"),18,ui.ink,true);
                ui.driveButtons(c,r,()->open(kind,name));
            }
            if(kind.equals(Work.ERRAND)){
                ui.label(c,ui.val(r,"location")+" · "+ui.val(r,"due"),16,ui.ink,false);
                ui.label(c,t("مصاريف النقل: ","Transport cost: ")+ui.val(r,"total")+" "+ui.val(r,"currency"),16,ui.ink,true);
                if(r.optBoolean("assigned")&&"Assigned".equals(r.optString("status")))ui.button(c,t("بدء المشوار","Start errand"),()->ui.call(()->Api.method(ui,"eup_administration.runner.start_errand",new JSONObject().put("name",name)),done->open(kind,name)),true);
                if(r.optBoolean("assigned")&&"In Progress".equals(r.optString("status"))){
                    ui.button(c,t("تسجيل مصروف وإيصال","Record fare and receipt"),()->form(name,true),true);
                    ui.button(c,r.optInt("rides")>0?t("إثبات التنفيذ","Submit completion proof"):t("إنهاء بلا رحلة كريم","Finish without a Careem ride"),()->form(name,false),false);
                }
            }
            LinearLayout history=ui.card();ui.label(history,t("سجل الطلب","Request history"),18,ui.ink,true);
            JSONArray events=r.getJSONArray("events");
            for(int i=0;i<events.length();i++){
                JSONObject event=events.getJSONObject(i);String state=event.getString("state");
                switch(state){case "Created":state=t("إنشاء الطلب","Created");break;
                    case "Stop arrival":state=t("وصول للمحطة","Arrived at stop");break;
                    case "Stop departure":state=t("مغادرة المحطة","Departed stop");break;
                    case "Destination arrival":state=t("وصول للوجهة","Arrived at destination");break;
                    default:state=work.status(state);}
                ui.label(history,state+" "+ui.val(event,"place"),16,ui.ink,true);
                ui.label(history,event.getString("at").split("\\.")[0],14,ui.muted,false);ui.gap(history,6);
            }
            ui.button(ui.body,t("النموذج الكامل","Full form"),()->work.desk(kind,name),false);
        });
    }
    void form(String name,boolean ride){
        clear();ui.frame(ride?t("تسجيل المصروف","Record fare"):t("إثبات التنفيذ","Completion proof"),true);
        LinearLayout c=ui.card();
        EditText pickup=ride?ui.field(c,t("نقطة الركوب","Pickup"),1):null,dropoff=ride?ui.field(c,t("نقطة النزول","Drop-off"),1):null;
        EditText fare=ride?ui.field(c,t("المبلغ","Fare"),8194):null,notes=ride?null:ui.field(c,t("ملاحظات التنفيذ","Completion notes"),1);
        String[] date={""};if(ride)ui.dateButton(c,t("موعد الرحلة","Ride time"),date,0);
        fileLabel=ui.label(c,t("صورة JPEG أو PNG حتى 8 ميجابايت","JPEG or PNG image up to 8 MB"),14,ui.muted,false);
        ui.button(c,t("تصوير","Take photo"),()->pick(true),false);ui.button(c,t("اختيار صورة","Select image"),()->pick(false),false);
        ui.button(c,t("إرسال","Submit"),()->{
            Uri source=selected;String from=ride?pickup.getText().toString().trim():"",to=ride?dropoff.getText().toString().trim():"",amount=ride?fare.getText().toString():"",comment=ride?"":notes.getText().toString().trim();
            if(source==null||(ride&&(from.isEmpty()||to.isEmpty()||amount.isEmpty()||date[0].isEmpty()))||(!ride&&comment.isEmpty())){ui.error(new IOException(t("أكمل الحقول واختر صورة","Complete the fields and select an image")));return;}
            ui.call(()->Api.method(ui,API+"evidence",new JSONObject().put("name",name).put("action",ride?"ride":"complete").put("image",encoded(source)).put("pickup",from).put("dropoff",to).put("ridden_at",date[0]).put("fare",amount).put("notes",comment)),done->open(Work.ERRAND,name));
        },true);
    }
    String encoded(Uri uri)throws Exception{
        try(InputStream in=ui.getContentResolver().openInputStream(uri);ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[32768];int count;
            while((count=in.read(buf))!=-1){if(out.size()+count>8*1024*1024)throw new IOException(t("الحد الأقصى 8 ميجابايت","Maximum file size is 8 MB"));out.write(buf,0,count);}
            return android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP);
        }
    }
    void pick(boolean capture){
        try{
            Intent intent;
            if(capture){
                camera=Uri.parse("content://"+ui.getPackageName()+".receipts/"+UUID.randomUUID()+".jpg");
                intent=new Intent(MediaStore.ACTION_IMAGE_CAPTURE).putExtra(MediaStore.EXTRA_OUTPUT,camera);
                intent.setClipData(ClipData.newRawUri("receipt",camera));intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
            }else intent=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("image/*").putExtra(Intent.EXTRA_MIME_TYPES,new String[]{"image/jpeg","image/png"});
            ui.startActivityForResult(intent,capture?61:62);
        }catch(ActivityNotFoundException e){ui.error(new IOException(t("التطبيق المطلوب غير متاح","No compatible app installed")));}
    }
    void result(int code,int status,Intent data){
        if(code!=61&&code!=62)return;
        if(code==61&&camera!=null)ui.revokeUriPermission(camera,Intent.FLAG_GRANT_READ_URI_PERMISSION|Intent.FLAG_GRANT_WRITE_URI_PERMISSION);
        if(status!=Activity.RESULT_OK||fileLabel==null)return;
        Uri uri=code==61?camera:data==null?null:data.getData();
        if(uri!=null&&"content".equals(uri.getScheme())){selected=uri;fileLabel.setText(t("تم اختيار الصورة","Image selected"));}
    }
    void clear(){if(camera!=null)ReceiptCamera.file(ui,camera).delete();selected=null;camera=null;fileLabel=null;}
}
