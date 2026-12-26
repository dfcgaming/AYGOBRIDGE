package android.os;
import java.io.FileDescriptor;
/** Local calls only. The framework's Binder needs Android's native code. */
public class Binder implements IBinder {
    private IInterface owner;
    private String descriptor;
    public void attachInterface(IInterface o, String d) { owner = o; descriptor = d; }
    public IInterface queryLocalInterface(String d) { return d.equals(descriptor) ? owner : null; }
    public String getInterfaceDescriptor() { return descriptor; }
    public boolean pingBinder() { return true; }
    public boolean isBinderAlive() { return true; }
    public void dump(FileDescriptor fd, String[] args) {}
    public void dumpAsync(FileDescriptor fd, String[] args) {}
    public void shellCommand(FileDescriptor in, FileDescriptor out, FileDescriptor err, String[] args,
        ShellCallback callback, ResultReceiver result) {}
    public final boolean transact(int code, Parcel data, Parcel reply, int flags) { throw new UnsupportedOperationException(); }
    protected boolean onTransact(int code, Parcel data, Parcel reply, int flags) throws RemoteException { return false; }
    public void linkToDeath(DeathRecipient recipient, int flags) {}
    public boolean unlinkToDeath(DeathRecipient recipient, int flags) { return true; }
}
