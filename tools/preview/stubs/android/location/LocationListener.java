package android.location;
public interface LocationListener { void onLocationChanged(Location l); void onStatusChanged(String p, int s, android.os.Bundle b); void onProviderEnabled(String p); void onProviderDisabled(String p); }
