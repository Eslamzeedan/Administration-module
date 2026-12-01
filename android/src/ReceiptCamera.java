package com.eupegypt.administration.stage;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import java.io.*;

/** Only the camera app granted this exact temporary URI can write the capture. */
public final class ReceiptCamera extends ContentProvider {
    static File file(Context c,Uri uri){
        String id=uri.getLastPathSegment();
        if(id==null||!id.matches("[a-f0-9-]{36}\\.jpg"))throw new IllegalArgumentException();
        return new File(c.getCacheDir(),id);
    }
    public boolean onCreate(){return true;}
    public String getType(Uri uri){return "image/jpeg";}
    public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException{
        return ParcelFileDescriptor.open(file(getContext(),uri),ParcelFileDescriptor.parseMode(mode));
    }
    public Cursor query(Uri uri,String[] projection,String selection,String[] args,String order){
        String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;
        MatrixCursor result=new MatrixCursor(columns);MatrixCursor.RowBuilder row=result.newRow();
        for(String col:columns)row.add(col.equals(OpenableColumns.DISPLAY_NAME)?"receipt.jpg":col.equals(OpenableColumns.SIZE)?file(getContext(),uri).length():null);
        return result;
    }
    public Uri insert(Uri u,ContentValues v){throw new UnsupportedOperationException();}
    public int update(Uri u,ContentValues v,String s,String[] a){throw new UnsupportedOperationException();}
    public int delete(Uri u,String s,String[] a){throw new UnsupportedOperationException();}
}
