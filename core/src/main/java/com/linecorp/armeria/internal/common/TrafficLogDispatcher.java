/*
 * Copyright 2026 LY Corporation
 *
 * LY Corporation licenses this file to you under the Apache License,
 * version 2.0 (the "License"); you may not use this file except in compliance
 * with the License. You may obtain a copy of the License at:
 *
 *   https://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS, WITHOUT
 * WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied. See the
 * License for the specific language governing permissions and limitations
 * under the License.
 */
package com.linecorp.armeria.internal.common;

import static java.util.Objects.requireNonNull;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linecorp.armeria.common.logging.TrafficLogEvent;
import com.linecorp.armeria.common.logging.TrafficLogger;

final class TrafficLogDispatcher {

    private static final Logger logger = LoggerFactory.getLogger(TrafficLogDispatcher.class);

    private final TrafficLogger trafficLogger;
    private boolean loggingFailureLogged;

    TrafficLogDispatcher(TrafficLogger trafficLogger) {
        this.trafficLogger = requireNonNull(trafficLogger, "trafficLogger");
    }

    boolean isNoop() {
        return trafficLogger == TrafficLogger.noop();
    }

    void log(TrafficLogEvent event, boolean request) {
        try {
            trafficLogger.log(event, request);
        } catch (Exception cause) {
            if (!loggingFailureLogged) {
                loggingFailureLogged = true;
                logger.warn("Traffic logger failed; dropping this event", cause);
            }
        }
    }
}
