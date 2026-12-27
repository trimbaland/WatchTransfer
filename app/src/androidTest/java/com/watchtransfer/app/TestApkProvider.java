package com.watchtransfer.app;
import android.content.*;
import android.database.Cursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import java.io.*;

/** Emulator-only fixture provider; exposes no user files or arbitrary paths. */
public final class TestApkProvider extends ContentProvider {
    @Override public boolean onCreate(){return true;}
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        if(!"r".equals(mode))throw new FileNotFoundException();
        File f;
        if("/apk".equals(uri.getPath()))f=new File(getContext().getApplicationInfo().sourceDir);
        else if("/bad".equals(uri.getPath())){
            f=new File(getContext().getCacheDir(),"bad-qa.apk");
            try(FileOutputStream out=new FileOutputStream(f)){out.write("not an APK".getBytes(java.nio.charset.StandardCharsets.UTF_8));}
            catch(IOException e){throw new FileNotFoundException("Fixture unavailable");}
        }else throw new FileNotFoundException();
        return ParcelFileDescriptor.open(f,ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public String getType(Uri uri){return "application/vnd.android.package-archive";}
    @Override public Cursor query(Uri u,String[] p,String s,String[] a,String o){return null;}
    @Override public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    @Override public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
    @Override public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
}
