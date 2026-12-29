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

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.linecorp.armeria.common.logging.TrafficLogEvent;
import com.linecorp.armeria.common.logging.TrafficLogger;

import io.netty.buffer.ByteBufUtil;

/**
 * Formats structured traffic events using the existing SLF4J TRACE categories.
 */
public final class DefaultTrafficLogger implements TrafficLogger {

    public static final DefaultTrafficLogger INSTANCE = new DefaultTrafficLogger();

    private static final Logger serverLogger =
            LoggerFactory.getLogger("com.linecorp.armeria.logging.traffic.server");
    private static final Logger clientLogger =
            LoggerFactory.getLogger("com.linecorp.armeria.logging.traffic.client");
    private static final Logger serverFrameLogger =
            LoggerFactory.getLogger("com.linecorp.armeria.logging.traffic.server.http2");
    private static final Logger clientFrameLogger =
            LoggerFactory.getLogger("com.linecorp.armeria.logging.traffic.client.http2");

    private DefaultTrafficLogger() {}

    private static Logger logger(boolean server, boolean http2) {
        if (http2) {
            return server ? serverFrameLogger : clientFrameLogger;
        }
        return server ? serverLogger : clientLogger;
    }

    @Override
    public void log(TrafficLogEvent event, boolean request) {
        final Logger logger = logger(event.isServer(), !(event instanceof TrafficLogEvent.RawHttp));
        if (!logger.isTraceEnabled()) {
            return;
        }
        final String stream = event.transportRequestId().isPresent() ?
                              "streamId=" + event.transportRequestId().getAsInt() + ' ' : "";
        final String direction = event.isServer() == request ? "INBOUND" : "OUTBOUND";
        logger.trace("connId={} peer={} {}{} {}", event.connectionId(), event.peerAddress(),
                     stream, direction, format(event));
    }

    private static String format(TrafficLogEvent event) {
        if (event instanceof TrafficLogEvent.RawHttp) {
            final TrafficLogEvent.RawHttp raw = (TrafficLogEvent.RawHttp) event;
            return "RAW_HTTP length=" + raw.content().readableBytes() +
                   " bytes=" + ByteBufUtil.hexDump(raw.content());
        }
        if (event instanceof TrafficLogEvent.Data) {
            final TrafficLogEvent.Data data = (TrafficLogEvent.Data) event;
            return "DATA padding=" + data.padding() + " endStream=" + data.endStream() +
                   " length=" + data.content().readableBytes() +
                   " bytes=" + ByteBufUtil.hexDump(data.content());
        }
        if (event instanceof TrafficLogEvent.Headers) {
            final TrafficLogEvent.Headers headers = (TrafficLogEvent.Headers) event;
            return "HEADERS headers=" + headers.headers() + " padding=" + headers.padding() +
                   " endStream=" + headers.endStream() +
                   " streamDependency=" + headers.streamDependency() +
                   " weight=" + headers.weight() + " exclusive=" + headers.exclusive();
        }
        if (event instanceof TrafficLogEvent.Priority) {
            final TrafficLogEvent.Priority priority = (TrafficLogEvent.Priority) event;
            return "PRIORITY streamDependency=" + priority.streamDependency() + " weight=" + priority.weight() +
                   " exclusive=" + priority.exclusive();
        }
        if (event instanceof TrafficLogEvent.Reset) {
            return "RST_STREAM errorCode=" + ((TrafficLogEvent.Reset) event).errorCode();
        }
        if (event instanceof TrafficLogEvent.Settings) {
            final TrafficLogEvent.Settings settings = (TrafficLogEvent.Settings) event;
            return "SETTINGS ack=" + settings.ack() + " settings=" + settings.settings();
        }
        if (event instanceof TrafficLogEvent.Ping) {
            final TrafficLogEvent.Ping ping = (TrafficLogEvent.Ping) event;
            return "PING ack=" + ping.ack() + " data=" + ping.data();
        }
        if (event instanceof TrafficLogEvent.PushPromise) {
            final TrafficLogEvent.PushPromise push = (TrafficLogEvent.PushPromise) event;
            return "PUSH_PROMISE promisedStreamId=" + push.promisedStreamId() + " headers=" + push.headers() +
                   " padding=" + push.padding();
        }
        if (event instanceof TrafficLogEvent.GoAway) {
            final TrafficLogEvent.GoAway goAway = (TrafficLogEvent.GoAway) event;
            return "GO_AWAY lastStreamId=" + goAway.lastStreamId() + " errorCode=" + goAway.errorCode() +
                   " bytes=" + ByteBufUtil.hexDump(goAway.debugData());
        }
        if (event instanceof TrafficLogEvent.WindowUpdate) {
            return "WINDOW_UPDATE windowSizeIncrement=" +
                   ((TrafficLogEvent.WindowUpdate) event).windowSizeIncrement();
        }
        if (event instanceof TrafficLogEvent.Unknown) {
            final TrafficLogEvent.Unknown unknown = (TrafficLogEvent.Unknown) event;
            return "UNKNOWN frameType=" + unknown.frameType() + " flags=" + unknown.flags() +
                   " bytes=" + ByteBufUtil.hexDump(unknown.content());
        }
        return event.getClass().getSimpleName();
    }
}
