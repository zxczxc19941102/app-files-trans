package com.lan.filetransfer;

import android.content.*;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import com.lan.filetransfer.core.SharedFile;
import java.io.*;

/** Read-only, grant-scoped provider for received files and an exported QR image. */
public final class ShareProvider extends ContentProvider {
    @Override public boolean onCreate(){return true;}
    private File resolve(Uri uri)throws FileNotFoundException {
        try {
            if(uri.getPathSegments().size()==1&&"qr.png".equals(uri.getLastPathSegment()))return new File(getContext().getCacheDir(),"qr.png");
            if(uri.getPathSegments().size()!=2||!"received".equals(uri.getPathSegments().get(0)))throw new FileNotFoundException("无效分享地址");
            AppState s=AppState.get(getContext());SharedFile f=s.repository().get(uri.getLastPathSegment());return s.repository().receivedFile(f);
        }catch(IOException|RuntimeException e){throw new FileNotFoundException("分享文件不可用");}
    }
    @Override public ParcelFileDescriptor openFile(Uri uri,String mode)throws FileNotFoundException {
        if(!"r".equals(mode))throw new FileNotFoundException("只读分享");return ParcelFileDescriptor.open(resolve(uri),ParcelFileDescriptor.MODE_READ_ONLY);
    }
    @Override public String getType(Uri uri){return "qr.png".equals(uri.getLastPathSegment())?"image/png":"application/octet-stream";}
    @Override public Cursor query(Uri uri,String[] projection,String selection,String[] args,String sort) {
        try {File f=resolve(uri);String[] columns=projection==null?new String[]{OpenableColumns.DISPLAY_NAME,OpenableColumns.SIZE}:projection;MatrixCursor c=new MatrixCursor(columns);Object[] values=new Object[columns.length];for(int i=0;i<columns.length;i++)values[i]=OpenableColumns.DISPLAY_NAME.equals(columns[i])?f.getName():OpenableColumns.SIZE.equals(columns[i])?f.length():null;c.addRow(values);return c;}
        catch(FileNotFoundException e){return null;}
    }
    @Override public Uri insert(Uri uri,ContentValues values){throw new UnsupportedOperationException("只读");}
    @Override public int update(Uri uri,ContentValues values,String selection,String[] args){throw new UnsupportedOperationException("只读");}
    @Override public int delete(Uri uri,String selection,String[] args){throw new UnsupportedOperationException("请通过应用删除文件");}
}
