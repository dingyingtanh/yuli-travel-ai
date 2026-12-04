package cn.huke.xingji.aicodehelper.ai.itinerary.copilot;

import cn.huke.xingji.aicodehelper.ai.itinerary.ItineraryPlan.Coordinates;

/** 与行程路线页一致的直线估时，不包含道路、活动时长和实时路况。 */
record CopilotTravelTime(Integer walkMinutes, Integer driveMinutes) {
    private static final double EARTH_RADIUS_KM = 6371.0088;
    private static final double WALK_SPEED_KM_H = 4.5;
    private static final double DRIVE_SPEED_KM_H = 30;

    static CopilotTravelTime between(Coordinates from, Coordinates to) {
        if (from == null || to == null) {
            return new CopilotTravelTime(null, null);
        }
        double fromLatitude = Math.toRadians(from.latitude().doubleValue());
        double toLatitude = Math.toRadians(to.latitude().doubleValue());
        double deltaLongitude = Math.toRadians(Math.IEEEremainder(
                to.longitude().doubleValue() - from.longitude().doubleValue(), 360));
        double latitudeComponent = Math.sin((toLatitude - fromLatitude) / 2);
        double longitudeComponent = Math.sin(deltaLongitude / 2);
        double component = latitudeComponent * latitudeComponent
                + Math.cos(fromLatitude) * Math.cos(toLatitude) * longitudeComponent * longitudeComponent;
        double distance = 2 * EARTH_RADIUS_KM * Math.asin(Math.sqrt(Math.min(1, Math.max(0, component))));
        return new CopilotTravelTime(minutes(distance, WALK_SPEED_KM_H), minutes(distance, DRIVE_SPEED_KM_H));
    }

    private static int minutes(double distanceKm, double speed) {
        return (int) Math.ceil(distanceKm * 60 / speed);
    }
}
