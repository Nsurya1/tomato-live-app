package com.tomato.live.common.validation;

import com.tomato.live.common.exception.ApiException;
import com.tomato.live.common.exception.ErrorCode;

public final class GeoValidation {

    private GeoValidation() {
    }

    public static void validateCoordinates(double lat, double lng) {
        if (Double.isNaN(lat) || Double.isInfinite(lat) || lat < -90.0 || lat > 90.0) {
            throw ApiException.badRequest(ErrorCode.VALIDATION_ERROR, "Latitude must be between -90 and 90");
        }
        if (Double.isNaN(lng) || Double.isInfinite(lng) || lng < -180.0 || lng > 180.0) {
            throw ApiException.badRequest(ErrorCode.VALIDATION_ERROR, "Longitude must be between -180 and 180");
        }
    }
}
