package android.location;
public class LocationManager {
    public static final String GPS_PROVIDER = "gps";
    public void requestLocationUpdates(String p, long t, float d, LocationListener l) { }
    public void removeUpdates(LocationListener l) { }
    public boolean isProviderEnabled(String p) { return true; }
    public Location getLastKnownLocation(String p) { return null; }
}
