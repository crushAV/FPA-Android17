package android.content.pm;

import android.content.IntentSender;
import android.os.IInterface;
import android.os.ParcelFileDescriptor;

public interface IPackageInstallerSession extends IInterface {
    ParcelFileDescriptor openWrite(String name, long offsetBytes, long lengthBytes);
    ParcelFileDescriptor openRead(String name);
    void close();
    void commit(IntentSender statusReceiver, boolean forTransferred);
}