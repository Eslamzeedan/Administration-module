package com.eupegypt.administration.stage;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.http.X509TrustManagerExtensions;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.URL;
import java.security.KeyStore;
import java.security.MessageDigest;
import java.security.cert.Certificate;
import java.security.cert.CertificateException;
import java.security.cert.X509Certificate;
import java.util.HashMap;
import java.util.Map;
import javax.net.ssl.*;

/**
 * Server certificates the user chose to accept after a warning.
 * An acceptance covers one exact certificate on one server address; any other certificate warns again.
 * Without an acceptance the platform checks stay as they are.
 */
final class Trust {
    /** The connection stopped before any request, password or session was sent. */
    static final class Rejected extends SSLException {
        final String site;
        Rejected(String site,SSLException cause){
            super(Work.t("تعذر التحقق من شهادة السيرفر","Certificate check failed"),cause);
            this.site=site;
        }
    }

    private static final Map<String,SSLSocketFactory> factories=new HashMap<>();

    private static SharedPreferences store(){return Lang.app().getSharedPreferences("certificates",Context.MODE_PRIVATE);}
    static String accepted(String site){return store().getString(site,"");}
    static void accept(String site,X509Certificate certificate) throws CertificateException {
        store().edit().putString(site,fingerprint(certificate.getEncoded())).commit();
    }

    static String fingerprint(byte[] encoded) throws CertificateException {
        try {
            StringBuilder text=new StringBuilder();
            for(byte part:MessageDigest.getInstance("SHA-256").digest(encoded))
                text.append(text.length()==0?"":":").append(String.format(java.util.Locale.US,"%02X",part&0xff));
            return text.toString();
        } catch(java.security.NoSuchAlgorithmException e){throw new CertificateException(e);}
    }

    /** Protocol and network failures are not something the user can accept. */
    static boolean certificateProblem(Throwable error){
        for(Throwable e=error;e!=null;e=e.getCause())
            if(e instanceof CertificateException||e instanceof SSLPeerUnverifiedException)return true;
        return false;
    }

    static void prepare(HttpsURLConnection connection,String site) throws Exception {
        String known=accepted(site);
        if(known.isEmpty())return;
        String host=connection.getURL().getHost();
        connection.setSSLSocketFactory(factory(site,host,known));
        HostnameVerifier normal=HttpsURLConnection.getDefaultHostnameVerifier();
        connection.setHostnameVerifier((name,session)->{
            try {
                Certificate[] chain=session.getPeerCertificates();
                if(chain.length>0&&known.equals(fingerprint(chain[0].getEncoded())))return true;
            } catch(SSLPeerUnverifiedException|CertificateException ignored){}
            return normal.verify(name,session);
        });
    }

    /** One factory per acceptance, so that connections can still be reused. */
    private static synchronized SSLSocketFactory factory(String site,String host,String known) throws Exception {
        String key=site+" "+known;
        SSLSocketFactory ready=factories.get(key);
        if(ready!=null)return ready;
        TrustManagerFactory defaults=TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        defaults.init((KeyStore)null);
        X509TrustManagerExtensions normal=new X509TrustManagerExtensions((X509TrustManager)defaults.getTrustManagers()[0]);
        ready=context(new ServerCheck(){
            public void checkServerTrusted(X509Certificate[] chain,String type) throws CertificateException {
                if(!known.equals(fingerprint(chain[0].getEncoded())))normal.checkServerTrusted(chain,type,host);
            }
        });
        factories.put(key,ready);
        return ready;
    }

    /** Reads the certificate and always abandons the handshake, so nothing else reaches the server. */
    static X509Certificate inspect(String site) throws Exception {
        URL url=new URL(site);
        String host=url.getHost().replaceAll("^\\[|\\]$","");
        int port=url.getPort()<0?url.getDefaultPort():url.getPort();
        X509Certificate[] seen=new X509Certificate[1];
        SSLSocketFactory reader=context(new ServerCheck(){
            public void checkServerTrusted(X509Certificate[] chain,String type) throws CertificateException {
                seen[0]=chain[0];
                throw new CertificateException("Inspection only");
            }
        });
        try(Socket plain=new Socket()){
            plain.connect(new InetSocketAddress(host,port),9000);
            plain.setSoTimeout(9000);
            try(SSLSocket secure=(SSLSocket)reader.createSocket(plain,host,port,true)){secure.startHandshake();}
        } catch(IOException e){if(seen[0]==null)throw e;}
        return seen[0];
    }

    private abstract static class ServerCheck implements X509TrustManager {
        public void checkClientTrusted(X509Certificate[] chain,String type) throws CertificateException {
            throw new CertificateException("Not a server");
        }
        public X509Certificate[] getAcceptedIssuers(){return new X509Certificate[0];}
    }

    private static SSLSocketFactory context(X509TrustManager manager) throws Exception {
        SSLContext context=SSLContext.getInstance("TLS");
        context.init(null,new TrustManager[]{manager},null);
        return context.getSocketFactory();
    }
}
