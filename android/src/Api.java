package com.eupegypt.administration.stage;
import android.content.*;
import android.security.keystore.*;
import android.util.Base64;
import java.io.*;
import java.net.*;
import java.security.KeyStore;
import javax.crypto.*;
import javax.crypto.spec.GCMParameterSpec;
import org.json.*;

final class Api {
    static final String LEGACY_SITE="http://192.168.64.110:8004", TRIPS="eup_administration.trip_portal.";
    static android.content.SharedPreferences prefs(Context c){return c.getSharedPreferences("session",0);}
    /** The server answered, and refused. */
    static final class Refused extends IOException {
        final int status;
        Refused(int status,String message){super(message);this.status=status;}
    }
    static String activeSite(Context c){
        return prefs(c).getString("site",LEGACY_SITE);
    }
    static String lastSite(Context c){
        return c.getSharedPreferences("connection",0).getString("address","");
    }
    static String address(String input){
        String value=input.trim();
        if(!value.contains("://"))value="https://"+value;
        try{
            URI uri=new URI(value).parseServerAuthority();
            String host=uri.getHost();
            String scheme=uri.getScheme().toLowerCase(java.util.Locale.ROOT);
            int port=uri.getPort();
            if(host!=null && uri.getRawUserInfo()==null && uri.getRawQuery()==null && uri.getRawFragment()==null
                && (uri.getRawPath().isEmpty() || uri.getRawPath().equals("/"))
                && port!=0 && port<=65535 && !uri.getRawAuthority().endsWith(":")
                && (scheme.equals("https") || (scheme.equals("http") && host.equals("192.168.64.110")))){
                return new URI(scheme,null,host.toLowerCase(java.util.Locale.ROOT),port,null,null,null).toString();
            }
        }catch(URISyntaxException ignored){}
        throw new IllegalArgumentException(Work.t("اكتب عنوان HTTPS للسيرفر فقط، ويمكن إضافة رقم المنفذ.","Enter the HTTPS server address, optionally with a port."));
    }
    static JSONObject resource(Context c,String path,JSONObject data)throws Exception{
        String site,token;
        synchronized(Api.class){site=activeSite(c);token=sid(c);}
        return fetch(site,token,path,data,null);
    }
    static String enc(String s) throws Exception {return URLEncoder.encode(s,"UTF-8");}
    private static javax.crypto.SecretKey key() throws Exception {
        KeyStore store=KeyStore.getInstance("AndroidKeyStore"); store.load(null);
        if(!store.containsAlias("eup.sid")){
            KeyGenerator gen=KeyGenerator.getInstance("AES","AndroidKeyStore");
            gen.init(new KeyGenParameterSpec.Builder("eup.sid",3).setBlockModes("GCM").setEncryptionPaddings("NoPadding").build()); gen.generateKey();
        }
        return (javax.crypto.SecretKey)store.getKey("eup.sid",null);
    }
    static synchronized void save(Context c,String site,String sid,String user) throws Exception {
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.ENCRYPT_MODE,key());
        String token=Base64.encodeToString(cipher.doFinal(sid.getBytes("UTF-8")),2);
        prefs(c).edit().clear().putString("site",site).putString("token",token).putString("iv",Base64.encodeToString(cipher.getIV(),2)).putString("user",user).commit();
    }
    static synchronized String sid(Context c) throws Exception {
        String token=prefs(c).getString("token",null); if(token==null)return "";
        Cipher cipher=Cipher.getInstance("AES/GCM/NoPadding"); cipher.init(Cipher.DECRYPT_MODE,key(),new GCMParameterSpec(128,Base64.decode(prefs(c).getString("iv",""),2)));
        return new String(cipher.doFinal(Base64.decode(token,2)),"UTF-8");
    }
    static JSONObject fetch(String site,String sid,String path,JSONObject body,java.util.List<String> cookies) throws Exception {
        HttpURLConnection conn=(HttpURLConnection)new URL(site+path).openConnection();
        try {
            if(conn instanceof javax.net.ssl.HttpsURLConnection)Trust.prepare((javax.net.ssl.HttpsURLConnection)conn,site);
            conn.setInstanceFollowRedirects(false); conn.setConnectTimeout(9000); conn.setReadTimeout(15000);
            conn.setRequestProperty("Accept","application/json");
            if(!sid.isEmpty())conn.setRequestProperty("Cookie","sid="+sid);
            if(body!=null){
                if(!sid.isEmpty()){
                    String csrf=fetch(site,sid,"/api/method/eup_administration.mobile_session.csrf",null,null).getString("message");
                    conn.setRequestProperty("X-Frappe-CSRF-Token",csrf);
                }
                conn.setRequestMethod("POST"); conn.setDoOutput(true);conn.setRequestProperty("Content-Type","application/json");
                try(OutputStream o=conn.getOutputStream()){o.write(body.toString().getBytes("UTF-8"));}
            }
            int status=conn.getResponseCode();
            if(status<200 || status>=300)throw new Refused(status,failure(status,conn.getErrorStream()));
            if(cookies!=null)for(java.util.Map.Entry<String,java.util.List<String>> h:conn.getHeaderFields().entrySet())if("Set-Cookie".equalsIgnoreCase(h.getKey()))cookies.addAll(h.getValue());
            return new JSONObject(read(conn.getInputStream()));
        }catch(javax.net.ssl.SSLException e){
            if(!(e instanceof Trust.Rejected)&&Trust.certificateProblem(e))throw new Trust.Rejected(site,e);
            throw e;
        }finally{conn.disconnect();}
    }
    private static String read(InputStream input)throws IOException{
        StringBuilder result=new StringBuilder();
        try(BufferedReader r=new BufferedReader(new InputStreamReader(input,"UTF-8"))){String line;while((line=r.readLine())!=null)result.append(line);}
        return result.toString();
    }
    /** The server explains most refusals; without that text the user cannot correct the request. */
    static String failure(int status,InputStream error){
        if(status==401)return Lang.s(R.string.ui_incorrect_credentials_or_expired_session);
        String reason="";
        try{if(error!=null)reason=reason(read(error));}catch(IOException ignored){}
        if(!reason.isEmpty())return reason;
        return status==403?Lang.s(R.string.ui_your_account_does_not_have_permission):Lang.s(R.string.ui_request_failed)+status+")";
    }
    static String reason(String body){
        try{
            JSONArray messages=new JSONArray(new JSONObject(body).optString("_server_messages","[]"));
            for(int i=0;i<messages.length();i++){
                String raw=messages.optString(i),text=raw;
                try{text=new JSONObject(raw).optString("message");}catch(JSONException plain){}
                text=android.text.Html.fromHtml(text,0).toString().trim();
                if(!text.isEmpty())return text.length()>400?text.substring(0,400)+"…":text;
            }
        }catch(JSONException ignored){}
        return "";
    }
    static void login(Context c,String site,String user,String password)throws Exception{
        java.util.List<String> cookies=new java.util.ArrayList<>();
        fetch(site,"","/api/method/login",new JSONObject().put("usr",user).put("pwd",password),cookies);
        for(String raw:cookies) if(raw.startsWith("sid=")){
            String sid=raw.substring(4).split(";",2)[0];
            String account=fetch(site,sid,"/api/method/frappe.auth.get_logged_user",null,null).getString("message");
            if(!account.equals("Guest")){save(c,site,sid,account);c.getSharedPreferences("connection",0).edit().putString("address",site).apply();return;}
        }
        throw new IOException(Lang.s(R.string.ui_sign_in_failed_check_your_test_account_settings));
    }
    static JSONObject method(Context c,String method,JSONObject data)throws Exception{return resource(c,"/api/method/"+method,data);}
    static JSONArray inbox(Context c,String session,String user)throws Exception{
        JSONArray filter=new JSONArray().put(new JSONArray().put("for_user").put("=").put(user));
        String fields="[\"name\",\"subject\",\"creation\",\"read\",\"document_type\",\"document_name\"]";
        String site;
        synchronized(Api.class){if(session.isEmpty()||!session.equals(sid(c)))return new JSONArray();site=activeSite(c);}
        return fetch(site,session,"/api/resource/Notification%20Log?fields="+enc(fields)+"&filters="+enc(filter.toString())+"&order_by="+enc("creation desc, name desc")+"&limit_page_length=50",null,null).getJSONArray("data");
    }
}
