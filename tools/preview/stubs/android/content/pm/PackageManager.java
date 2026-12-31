package android.content.pm;
public class PackageManager { public static String[] packages; public String[] getPackagesForUid(int uid) { return packages; } public static boolean ccncCharge; public PackageInfo getPackageInfo(String p, int f) { if (p.equals("dev.ccnc.charge") && !ccncCharge) throw new RuntimeException(p); return new PackageInfo(); } }
