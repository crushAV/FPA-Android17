package fpa.remote;

interface IRemoteAccessService {
    Bundle requestRemotePreferences(String modulePackageName, String group) = 1;
    void updateRemotePreferences(String modulePackageName, String group, in Bundle diff) = 2;
    void deleteRemotePreferences(String modulePackageName, String group) = 3;

    String[] listRemoteFiles(String modulePackageName) = 10;
    ParcelFileDescriptor openRemoteFile(String modulePackageName, String name) = 11;
    boolean deleteRemoteFile(String modulePackageName, String name) = 12;
}

