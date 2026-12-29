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
package com.linecorp.armeria.common.logging;

import static com.google.common.base.Preconditions.checkArgument;

import com.google.common.hash.Hashing;

import com.linecorp.armeria.common.annotation.UnstableApi;
import com.linecorp.armeria.internal.common.DefaultTrafficLogger;
import com.linecorp.armeria.internal.common.NoopTrafficLogger;

/**
 * Consumes raw HTTP byte chunks and HTTP/2 frame observations on transport event loops.
 * Implementations must be thread-safe and non-blocking. Custom callbacks receive events regardless
 * of SLF4J logger levels and are responsible for selecting, formatting and recording events.
 * Byte payloads are borrowed and must be consumed or copied before the callback returns.
 */
@UnstableApi
@FunctionalInterface
public interface TrafficLogger {

    /**
     * Returns a no-op logger. The transport skips event construction when this logger is configured.
     */
    static TrafficLogger noop() {
        return NoopTrafficLogger.INSTANCE;
    }

    /**
     * Returns the default SLF4J logger, using the existing client/server traffic TRACE categories.
     * All events are selected, subject to the configured SLF4J logger levels.
     */
    static TrafficLogger always() {
        return DefaultTrafficLogger.INSTANCE;
    }

    /**
     * Returns a logger which selects events at the specified {@code rate} between {@code 0} and
     * {@code 1}, inclusive, before delegating to {@link #always()}.
     * Selection uses a deterministic hash of the connection ID and transport request ID, so all events
     * for the same pair, including both directions, receive the same decision.
     * Raw chunks use ID {@code -1}; HTTP/2 connection frames use ID {@code 0}.
     */
    static TrafficLogger sampled(double rate) {
        checkArgument(rate >= 0 && rate <= 1, "rate: %s (expected: 0 <= rate <= 1)", rate);
        if (rate == 0) {
            return noop();
        }
        if (rate == 1) {
            return always();
        }
        return (event, request) -> {
            final String key = event.connectionId() + '/' + event.transportRequestId().orElse(-1);
            final long hash = Hashing.murmur3_128().hashUnencodedChars(key).asLong();
            final double score = (hash >>> 11) * 0x1.0p-53;
            if (score < rate) {
                always().log(event, request);
            }
        };
    }

    /**
     * Logs an event. The request direction is inbound on a server and outbound on a client.
     * The same convention applies to connection frames and raw chunks without request attribution.
     */
    void log(TrafficLogEvent event, boolean request);
}
