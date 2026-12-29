/*
 * Copyright 2014 The Netty Project
 * Copyright 2026 LY Corporation
 *
 * The Netty Project licenses this file to you under the Apache License,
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

import com.linecorp.armeria.common.logging.TrafficLogEvent;
import com.linecorp.armeria.common.logging.TrafficLogger;

import io.netty.buffer.ByteBuf;
import io.netty.channel.ChannelHandlerContext;
import io.netty.handler.codec.http2.Http2Flags;
import io.netty.handler.codec.http2.Http2FrameLogger;
import io.netty.handler.codec.http2.Http2Headers;
import io.netty.handler.codec.http2.Http2Settings;
import io.netty.handler.logging.LogLevel;

/**
 * Reports structured HTTP/2 events to a configured traffic logger.
 */
public final class TrafficHttp2FrameLogger extends Http2FrameLogger {

    private final boolean server;
    private final TrafficLogDispatcher dispatcher;

    public TrafficHttp2FrameLogger(boolean server, TrafficLogger trafficLogger) {
        super(LogLevel.TRACE);
        this.server = server;
        dispatcher = new TrafficLogDispatcher(trafficLogger);
    }

    @Override
    public boolean isEnabled() {
        return !dispatcher.isNoop();
    }

    @Override
    public void logData(Direction direction, ChannelHandlerContext ctx, int streamId, ByteBuf data, int padding,
                        boolean endStream) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Data(ctx.channel(), server, streamId, data,
                       padding, endStream),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logHeaders(Direction direction, ChannelHandlerContext ctx, int streamId, Http2Headers headers,
                           int padding, boolean endStream) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Headers(ctx.channel(), server, streamId,
                       headers, padding, endStream, -1, (short) 0, false),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logHeaders(Direction direction, ChannelHandlerContext ctx, int streamId, Http2Headers headers,
                           int streamDependency, short weight, boolean exclusive, int padding,
                           boolean endStream) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Headers(ctx.channel(), server, streamId,
                       headers, padding, endStream, streamDependency, weight, exclusive),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logPriority(Direction direction, ChannelHandlerContext ctx, int streamId, int streamDependency,
                            short weight, boolean exclusive) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Priority(ctx.channel(), server, streamId,
                       streamDependency, weight, exclusive),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logRstStream(Direction direction, ChannelHandlerContext ctx, int streamId, long errorCode) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Reset(ctx.channel(), server, streamId,
                       errorCode),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logSettingsAck(Direction direction, ChannelHandlerContext ctx) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Settings(ctx.channel(), server, null, true),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logSettings(Direction direction, ChannelHandlerContext ctx, Http2Settings settings) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Settings(ctx.channel(), server, settings,
                       false),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logPing(Direction direction, ChannelHandlerContext ctx, long data) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Ping(ctx.channel(), server, data, false),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logPingAck(Direction direction, ChannelHandlerContext ctx, long data) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Ping(ctx.channel(), server, data, true),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logPushPromise(Direction direction, ChannelHandlerContext ctx, int streamId,
                               int promisedStreamId, Http2Headers headers, int padding) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.PushPromise(ctx.channel(), server, streamId,
                       promisedStreamId, headers, padding),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logGoAway(Direction direction, ChannelHandlerContext ctx, int lastStreamId, long errorCode,
                          ByteBuf debugData) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.GoAway(ctx.channel(), server, lastStreamId,
                       errorCode, debugData),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logWindowsUpdate(Direction direction, ChannelHandlerContext ctx, int streamId,
                                 int windowSizeIncrement) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.WindowUpdate(ctx.channel(), server, streamId,
                       windowSizeIncrement),
                       server == (direction == Direction.INBOUND));
    }

    @Override
    public void logUnknownFrame(Direction direction, ChannelHandlerContext ctx, byte frameType, int streamId,
                                Http2Flags flags, ByteBuf data) {
        if (dispatcher.isNoop()) {
            return;
        }
        dispatcher.log(new TrafficLogEvent.Unknown(ctx.channel(), server, streamId,
                       frameType, flags.value(), data),
                       server == (direction == Direction.INBOUND));
    }
}
