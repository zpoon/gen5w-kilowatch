package android.content.pm;
public class PackageManager { public static String[] packages; public String[] getPackagesForUid(int uid) { return packages; } public PackageInfo getPackageInfo(String p, int f) { return new PackageInfo(); } }
