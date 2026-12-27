package dev.monolith.offline.demo;
import android.app.Activity;
import android.os.Bundle;
import android.webkit.*;
import java.io.*;
public final class Offline extends Activity {
    private WebView view;
    @Override public void onCreate(Bundle state) {
        super.onCreate(state);
        view=new WebView(this);
        WebSettings s=view.getSettings();
        s.setAllowFileAccess(false);
        s.setAllowContentAccess(false);
        s.setBlockNetworkLoads(true);
        s.setJavaScriptEnabled(true);
        view.setWebViewClient(new WebViewClient(){
            @Override public boolean shouldOverrideUrlLoading(WebView w,WebResourceRequest r){return true;}
            @Override public WebResourceResponse shouldInterceptRequest(WebView w,WebResourceRequest r){
                return new WebResourceResponse("text/plain","utf-8",new ByteArrayInputStream(new byte[0]));
            }
        });
        setContentView(view);
        try(InputStream in=getAssets().open("game.html");ByteArrayOutputStream out=new ByteArrayOutputStream()){
            byte[] buf=new byte[8192];
            int n;
            while((n=in.read(buf))!=-1)out.write(buf,0,n);
            view.loadData(android.util.Base64.encodeToString(out.toByteArray(),android.util.Base64.NO_WRAP),"text/html","base64");
        } catch(IOException ex){finish();}
    }
    @Override protected void onDestroy(){view.destroy();super.onDestroy();}
}
