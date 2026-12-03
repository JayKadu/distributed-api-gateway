package com.apigw.gateway.config;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;

import java.util.UUID;

/**
 * Identifies this gateway replica. Returned in the X-Gateway-Instance header so clients
 * (and the dashboard) can see the load balancer spreading traffic across instances.
 */
@Component
public class InstanceInfo {

    private final String id;

    public InstanceInfo(@Value("${INSTANCE_ID:${HOSTNAME:}}") String configured) {
        this.id = StringUtils.hasText(configured) ? configured : "gw-" + UUID.randomUUID().toString().substring(0, 8);
    }

    public String id() {
        return id;
    }
}
