package com.citywalk.platform.common.util;

/**
 * 地理工具。
 * 坐标约定:库内统一存 WGS84;上中国大陆商业底图展示需转 GCJ-02,跳转第三方导航同理(详见 docs 评审结论)。
 */
public final class GeoUtil {

    private GeoUtil() {
    }

    private static final double EARTH_RADIUS_M = 6371008.8;

    /** 球面距离(米),Haversine 公式 */
    public static double distanceMeters(double lng1, double lat1, double lng2, double lat2) {
        double dLat = Math.toRadians(lat2 - lat1);
        double dLng = Math.toRadians(lng2 - lng1);
        double a = Math.sin(dLat / 2) * Math.sin(dLat / 2)
                + Math.cos(Math.toRadians(lat1)) * Math.cos(Math.toRadians(lat2))
                * Math.sin(dLng / 2) * Math.sin(dLng / 2);
        return 2 * EARTH_RADIUS_M * Math.asin(Math.min(1.0, Math.sqrt(a)));
    }
}
