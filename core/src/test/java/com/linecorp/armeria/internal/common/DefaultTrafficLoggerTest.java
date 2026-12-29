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

import static org.assertj.core.api.Assertions.assertThat;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.function.BiFunction;
import java.util.stream.Stream;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.slf4j.LoggerFactory;

import com.linecorp.armeria.common.logging.TrafficLogEvent;
import com.linecorp.armeria.common.logging.TrafficLogger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.DefaultChannelId;
import io.netty.handler.codec.http2.DefaultHttp2Headers;
import io.netty.handler.codec.http2.Http2Settings;

class DefaultTrafficLoggerTest {

    @ParameterizedTest
    @MethodSource("events")
    void formatsEachEventType(String expected, BiFunction<Channel, ByteBuf, TrafficLogEvent> factory) {
        final Channel channel = mock(Channel.class);
        when(channel.id()).thenReturn(DefaultChannelId.newInstance());
        when(channel.remoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 8080));
        final ByteBuf content = Unpooled.copiedBuffer("abc", StandardCharsets.UTF_8);
        final TrafficLogEvent event = factory.apply(channel, content);
        final String category =
                event instanceof TrafficLogEvent.RawHttp ? "com.linecorp.armeria.logging.traffic.server"
                                                        : "com.linecorp.armeria.logging.traffic.server.http2";
        final Logger logger = (Logger) LoggerFactory.getLogger(category);
        final Level oldLevel = logger.getLevel();
        final boolean oldAdditive = logger.isAdditive();
        final ListAppender<ILoggingEvent> output = new ListAppender<>();
        output.start();
        logger.setLevel(Level.TRACE);
        logger.setAdditive(false);
        logger.addAppender(output);
        try {
            TrafficLogger.always().log(event, true);
            assertThat(output.list).singleElement().satisfies(log -> {
                assertThat(log.getMarker()).isNull();
                assertThat(log.getFormattedMessage()).contains(expected)
                        .contains("connId=" + event.connectionId())
                        .contains("peer=" + event.peerAddress())
                        .contains("INBOUND");
            });
            assertThat(content.readerIndex()).isZero();
        } finally {
            logger.detachAppender(output);
            logger.setLevel(oldLevel);
            logger.setAdditive(oldAdditive);
            output.stop();
            content.release();
        }
    }

    private static Stream<Arguments> events() {
        return Stream.of(
                event("RAW_HTTP length=3 bytes=616263", (ch, b) -> new TrafficLogEvent.RawHttp(ch, true, b)),
                event("DATA padding=2 endStream=true length=3 bytes=616263",
                      (ch, b) -> new TrafficLogEvent.Data(ch, true, 3, b, 2, true)),
                event("HEADERS", (ch, b) -> new TrafficLogEvent.Headers(
                        ch, true, 3, new DefaultHttp2Headers().status("200"), 0, true, -1, (short) 0, false)),
                event("PRIORITY streamDependency=1", (ch, b) ->
                        new TrafficLogEvent.Priority(ch, true, 3, 1, (short) 2, false)),
                event("RST_STREAM errorCode=8", (ch, b) -> new TrafficLogEvent.Reset(ch, true, 3, 8)),
                event("SETTINGS ack=false", (ch, b) -> new TrafficLogEvent.Settings(
                        ch, true, new Http2Settings().initialWindowSize(100), false)),
                event("SETTINGS ack=true", (ch, b) -> new TrafficLogEvent.Settings(ch, true, null, true)),
                event("PING ack=false data=7", (ch, b) -> new TrafficLogEvent.Ping(ch, true, 7, false)),
                event("PING ack=true data=7", (ch, b) -> new TrafficLogEvent.Ping(ch, true, 7, true)),
                event("PUSH_PROMISE promisedStreamId=4", (ch, b) -> new TrafficLogEvent.PushPromise(
                        ch, true, 3, 4, new DefaultHttp2Headers().method("GET"), 0)),
                event("GO_AWAY lastStreamId=3 errorCode=0 bytes=616263", (ch, b) ->
                        new TrafficLogEvent.GoAway(ch, true, 3, 0, b)),
                event("WINDOW_UPDATE windowSizeIncrement=100", (ch, b) ->
                        new TrafficLogEvent.WindowUpdate(ch, true, 0, 100)),
                event("UNKNOWN frameType=250 flags=1 bytes=616263", (ch, b) ->
                        new TrafficLogEvent.Unknown(ch, true, 3, (byte) 250, 1, b)));
    }

    private static Arguments event(String expected, BiFunction<Channel, ByteBuf, TrafficLogEvent> factory) {
        return Arguments.of(expected, factory);
    }
}
