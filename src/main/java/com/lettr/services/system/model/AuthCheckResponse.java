package com.lettr.services.system.model;

import com.google.gson.annotations.SerializedName;

import javax.annotation.Nonnull;
import javax.annotation.Nullable;

/**
 * Response from the API key validation endpoint.
 */
public class AuthCheckResponse {

    @SerializedName("team_id")
    private int teamId;

    private String region;

    private String timestamp;

    public int getTeamId() { return teamId; }
    /** The data region of the team's account, "eu" or "us". */
    @Nullable public String getRegion() { return region; }
    @Nonnull public String getTimestamp() { return timestamp; }

    @Override
    public String toString() {
        return "AuthCheckResponse{teamId=" + teamId + ", region='" + region + "', timestamp='" + timestamp + "'}";
    }
}
