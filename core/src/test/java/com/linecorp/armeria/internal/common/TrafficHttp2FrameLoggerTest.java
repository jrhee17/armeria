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
import static org.assertj.core.api.Assertions.assertThatCode;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;

import com.linecorp.armeria.common.logging.TrafficLogEvent;
import com.linecorp.armeria.common.logging.TrafficLogger;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.DefaultChannelId;
import io.netty.handler.codec.http2.Http2Flags;
import io.netty.handler.codec.http2.Http2FrameLogger.Direction;
import io.netty.handler.codec.http2.Http2Headers;
import io.netty.handler.codec.http2.Http2Settings;

class TrafficHttp2FrameLoggerTest {

    @Test
    void noopSkipsAllFrameEventConstruction() {
        final TrafficHttp2FrameLogger frameLogger = new TrafficHttp2FrameLogger(true, TrafficLogger.noop());
        final ChannelHandlerContext ctx = mock(ChannelHandlerContext.class);
        final ByteBuf content = mock(ByteBuf.class);
        final Http2Headers headers = mock(Http2Headers.class);
        final Http2Settings settings = new Http2Settings();
        final Http2Flags flags = new Http2Flags();
        assertThat(frameLogger.isEnabled()).isFalse();

        frameLogger.logData(Direction.INBOUND, ctx, 3, content, 0, false);
        frameLogger.logHeaders(Direction.INBOUND, ctx, 3, headers, 0, false);
        frameLogger.logHeaders(Direction.INBOUND, ctx, 3, headers, 0, (short) 1, false, 0, false);
        frameLogger.logPriority(Direction.INBOUND, ctx, 3, 0, (short) 1, false);
        frameLogger.logRstStream(Direction.INBOUND, ctx, 3, 0);
        frameLogger.logSettingsAck(Direction.INBOUND, ctx);
        frameLogger.logSettings(Direction.INBOUND, ctx, settings);
        frameLogger.logPing(Direction.INBOUND, ctx, 1);
        frameLogger.logPingAck(Direction.INBOUND, ctx, 1);
        frameLogger.logPushPromise(Direction.INBOUND, ctx, 3, 4, headers, 0);
        frameLogger.logGoAway(Direction.INBOUND, ctx, 3, 0, content);
        frameLogger.logWindowsUpdate(Direction.INBOUND, ctx, 0, 100);
        frameLogger.logUnknownFrame(Direction.INBOUND, ctx, (byte) 250, 3, flags, content);

        verifyNoInteractions(ctx, content, headers);
    }

    @ParameterizedTest
    @CsvSource({ "true, INBOUND, true", "true, OUTBOUND, false",
                 "false, INBOUND, false", "false, OUTBOUND, true" })
    void customLoggerReceivesTypedEvents(boolean server, Direction direction, boolean request) {
        final ChannelHandlerContext ctx = context();
        final List<TrafficLogEvent> seen = new ArrayList<>();
        final TrafficLogger trafficLogger = (event, isRequest) -> {
            assertThat(isRequest).isEqualTo(request);
            assertThat(event.connectionId()).isEqualTo(ctx.channel().id().asLongText());
            assertThat(event.peerAddress()).isEqualTo(ctx.channel().remoteAddress());
            final TrafficLogEvent.Data data = (TrafficLogEvent.Data) event;
            assertThat(data.transportRequestId().getAsInt()).isEqualTo(3);
            assertThat(data.padding()).isEqualTo(2);
            assertThat(data.endStream()).isTrue();
            assertThat(data.content().isReadOnly()).isTrue();
            assertThat(data.content().readByte()).isEqualTo((byte) 'b');
            seen.add(event);
        };
        final ByteBuf content = Unpooled.copiedBuffer("body", StandardCharsets.UTF_8);
        try {
            new TrafficHttp2FrameLogger(server, trafficLogger)
                    .logData(direction, ctx, 3, content, 2, true);
            assertThat(seen).hasSize(1);
            assertThat(content.readerIndex()).isZero();
            assertThat(content.refCnt()).isEqualTo(1);
        } finally {
            content.release();
        }
    }

    @Test
    void connectionEventsAndCallbackFailuresDoNotAffectTransport() {
        final List<TrafficLogEvent> seen = new ArrayList<>();
        final TrafficLogger trafficLogger = (event, request) -> {
            seen.add(event);
            assertThat(event.transportRequestId().getAsInt()).isZero();
            throw new IllegalStateException("logger failure");
        };
        final ByteBuf debug = Unpooled.copiedBuffer("debug", StandardCharsets.UTF_8);
        try {
            assertThatCode(() -> new TrafficHttp2FrameLogger(true, trafficLogger)
                    .logGoAway(Direction.OUTBOUND, context(), 3, 0, debug)).doesNotThrowAnyException();
            assertThat(seen).singleElement().isInstanceOf(TrafficLogEvent.GoAway.class);
            assertThat(debug.refCnt()).isEqualTo(1);
        } finally {
            debug.release();
        }
    }

    @Test
    void defaultLoggerChecksItsOwnLevelBeforeFormatting() {
        final Logger logger =
                (Logger) LoggerFactory.getLogger("com.linecorp.armeria.logging.traffic.server.http2");
        final Level oldLevel = logger.getLevel();
        logger.setLevel(Level.OFF);
        try {
            final ChannelHandlerContext ctx = context();
            final ByteBuf content = mock(ByteBuf.class);
            when(content.asReadOnly()).thenReturn(content);
            new TrafficHttp2FrameLogger(true, TrafficLogger.always())
                    .logData(Direction.INBOUND, ctx, 3, content, 0, false);
            verify(content).asReadOnly();
            verifyNoMoreInteractions(content);
        } finally {
            logger.setLevel(oldLevel);
        }
    }

    private static ChannelHandlerContext context() {
        final ChannelHandlerContext ctx = mock(ChannelHandlerContext.class);
        final Channel channel = mock(Channel.class);
        when(ctx.channel()).thenReturn(channel);
        when(channel.id()).thenReturn(DefaultChannelId.newInstance());
        when(channel.remoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 8080));
        return ctx;
    }
}
