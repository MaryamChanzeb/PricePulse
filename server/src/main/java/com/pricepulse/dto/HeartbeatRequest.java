package com.pricepulse.dto;

/** The extension's usage heartbeat: seconds the shopper was really using a shop page since the last one. */
public record HeartbeatRequest(Integer activeSeconds) {
}
