package com.eupegypt.administration.stage;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Bitmap;
import android.net.Uri;
import android.os.Bundle;
import android.webkit.*;
import android.view.*;
import android.widget.*;
import java.io.ByteArrayInputStream;

/** Advanced Frappe forms, reports and workflow actions use the installed server's client scripts. */
public class ServiceDesk extends Activity {
    private WebView web;
    private ValueCallback<Uri[]> upload;
    private Uri SITE;
    private boolean sameSite(Uri url){
        return SITE.getScheme().equals(url.getScheme()) && SITE.getHost().equals(url.getHost())
            && SITE.getPort()==url.getPort() && url.getUserInfo()==null;
    }
    protected void attachBaseContext(android.content.Context base){super.attachBaseContext(Lang.wrap(base));}
    public void onCreate(Bundle state){
        super.onCreate(state);
        SITE=Uri.parse(Api.activeSite(this));
        String path=getIntent().getStringExtra("path");
        if(path==null||!path.startsWith("/desk/")||!sameSite(Uri.parse(SITE.toString()+path))){finish();return;}
        LinearLayout root=new LinearLayout(this);root.setOrientation(1);root.setLayoutDirection(Lang.direction());setContentView(root);
        LinearLayout head=new LinearLayout(this);head.setGravity(Gravity.CENTER_VERTICAL);root.addView(head);
        Button close=new Button(this);close.setText(Lang.s(R.string.ui_back_to_app));close.setOnClickListener(v->finish());head.addView(close);
        TextView title=new TextView(this);title.setText(getIntent().getStringExtra("label"));head.addView(title);
        ProgressBar progress=new ProgressBar(this,null,android.R.attr.progressBarStyleHorizontal);root.addView(progress);
        web=new WebView(this);root.addView(web,new LinearLayout.LayoutParams(-1,0,1));
        WebSettings s=web.getSettings();s.setJavaScriptEnabled(true);s.setDomStorageEnabled(true);
        s.setAllowFileAccess(false);s.setAllowContentAccess(false);s.setSupportMultipleWindows(false);
        CookieManager cookies=CookieManager.getInstance();cookies.setAcceptThirdPartyCookies(web,false);
        web.setWebViewClient(new WebViewClient(){
            /** Only the exact certificate accepted in the app may continue here. */
            public void onReceivedSslError(WebView v,SslErrorHandler handler,android.net.http.SslError error){
                try {
                    byte[] encoded=android.net.http.SslCertificate.saveState(error.getCertificate()).getByteArray("x509-certificate");
                    String known=Trust.accepted(Api.activeSite(ServiceDesk.this));
                    if(encoded!=null&&!known.isEmpty()&&sameSite(Uri.parse(error.getUrl()))&&known.equals(Trust.fingerprint(encoded))){handler.proceed();return;}
                } catch(java.security.cert.CertificateException ignored){}
                handler.cancel();
                Toast.makeText(ServiceDesk.this,Work.t("تعذر التحقق من شهادة السيرفر. ارجع إلى التطبيق وأعد المحاولة.","Certificate check failed. Go back to the app and try again."),Toast.LENGTH_LONG).show();
            }
            public boolean shouldOverrideUrlLoading(WebView v,WebResourceRequest r){return !sameSite(r.getUrl());}
            public WebResourceResponse shouldInterceptRequest(WebView v,WebResourceRequest r){
                String scheme=r.getUrl().getScheme();
                if(("http".equals(scheme)||"https".equals(scheme))&&!sameSite(r.getUrl()))return new WebResourceResponse("text/plain","UTF-8",new ByteArrayInputStream(new byte[0]));
                return null;
            }
        });
        web.setWebChromeClient(new WebChromeClient(){
            public void onProgressChanged(WebView v,int p){progress.setProgress(p);progress.setVisibility(p<100?View.VISIBLE:View.GONE);}
            public boolean onShowFileChooser(WebView v,ValueCallback<Uri[]> reply,FileChooserParams params){
                if(upload!=null)upload.onReceiveValue(null);upload=reply;
                Intent pick=new Intent(Intent.ACTION_OPEN_DOCUMENT).addCategory(Intent.CATEGORY_OPENABLE).setType("*/*");
                if(params.getMode()==FileChooserParams.MODE_OPEN_MULTIPLE)pick.putExtra(Intent.EXTRA_ALLOW_MULTIPLE,true);
                try{startActivityForResult(pick,10);}catch(android.content.ActivityNotFoundException e){upload.onReceiveValue(null);upload=null;}return true;
            }
        });
        try{
            String sid=Api.sid(this);
            if(sid.isEmpty()){finish();return;}
            cookies.setCookie(SITE.toString(),"sid="+sid+"; Path=/; HttpOnly; SameSite=Lax"+("https".equals(SITE.getScheme())?"; Secure":""),ok->{
                if(ok&&!isFinishing()&&!isDestroyed())web.loadUrl(Uri.parse(SITE.toString()+path).buildUpon().appendQueryParameter("_lang",Lang.code()).build().toString());
            });
        }catch(Exception e){finish();}
    }
    protected void onActivityResult(int request,int result,Intent data){
        super.onActivityResult(request,result,data);
        if(request!=10||upload==null)return;
        java.util.ArrayList<Uri> files=new java.util.ArrayList<>();
        if(result==RESULT_OK && data!=null){
            if(data.getClipData()!=null)for(int i=0;i<data.getClipData().getItemCount();i++)files.add(data.getClipData().getItemAt(i).getUri());
            else if(data.getData()!=null)files.add(data.getData());
        }
        files.removeIf(uri->uri==null||!"content".equals(uri.getScheme()));
        upload.onReceiveValue(files.isEmpty()?null:files.toArray(new Uri[0]));upload=null;
    }
    public void onBackPressed(){if(web!=null&&web.canGoBack())web.goBack();else finish();}
    protected void onDestroy(){if(upload!=null)upload.onReceiveValue(null);if(web!=null){((ViewGroup)web.getParent()).removeView(web);web.destroy();}super.onDestroy();}
}
