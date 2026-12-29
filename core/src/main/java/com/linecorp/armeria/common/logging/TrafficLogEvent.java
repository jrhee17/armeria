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

import static java.util.Objects.requireNonNull;

import java.net.SocketAddress;
import java.util.Map;
import java.util.OptionalInt;

import com.google.common.collect.ImmutableMap;

import com.linecorp.armeria.common.HttpHeaders;
import com.linecorp.armeria.common.HttpHeadersBuilder;
import com.linecorp.armeria.common.annotation.Nullable;
import com.linecorp.armeria.common.annotation.UnstableApi;

import io.netty.buffer.ByteBuf;
import io.netty.channel.Channel;
import io.netty.handler.codec.http2.Http2Headers;
import io.netty.handler.codec.http2.Http2Settings;

/**
 * A raw HTTP byte chunk or an HTTP/2 frame observation, with a snapshot of its connection metadata.
 * Byte buffers are borrowed, read-only views valid only during {@link TrafficLogger#log}.
 * A callback must not release them and must copy bytes it wishes to retain asynchronously.
 * Header and settings snapshots are immutable and may be retained.
 */
@UnstableApi
public abstract class TrafficLogEvent {

    private final String connectionId;
    @Nullable
    private final SocketAddress peerAddress;
    private final boolean server;
    private final int transportRequestId;

    TrafficLogEvent(Channel channel, boolean server, int transportRequestId) {
        connectionId = channel.id().asLongText();
        peerAddress = channel.remoteAddress();
        this.server = server;
        this.transportRequestId = transportRequestId;
    }

    /**
     * Returns the full Netty channel ID, local to this endpoint.
     */
    public final String connectionId() {
        return connectionId;
    }

    /**
     * Returns the actual socket peer, if the channel has a remote address.
     */
    @Nullable
    public final SocketAddress peerAddress() {
        return peerAddress;
    }

    /**
     * Returns whether this event was observed by a server rather than a client.
     */
    public final boolean isServer() {
        return server;
    }

    /**
     * Returns the stream/request ID, or an empty value for raw chunks without request attribution.
     * HTTP/2 connection frames have the present value {@code 0}.
     */
    public final OptionalInt transportRequestId() {
        return transportRequestId >= 0 ? OptionalInt.of(transportRequestId) : OptionalInt.empty();
    }

    private static HttpHeaders snapshotHeaders(Http2Headers headers) {
        final HttpHeadersBuilder copy = HttpHeaders.builder();
        requireNonNull(headers, "headers").forEach(entry ->
                copy.add(entry.getKey(), entry.getValue().toString()));
        return copy.build();
    }

    private static Map<Integer, Long> snapshotSettings(@Nullable Http2Settings settings) {
        if (settings == null) {
            return ImmutableMap.of();
        }
        final ImmutableMap.Builder<Integer, Long> copy = ImmutableMap.builder();
        settings.forEach((key, value) -> copy.put((int) key, value));
        return copy.build();
    }

    /**
     * A serialized HTTP byte chunk, which may span multiple messages or streams.
     */
    public static final class RawHttp extends TrafficLogEvent {

        private final ByteBuf content;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public RawHttp(Channel channel, boolean server, ByteBuf content) {
            super(channel, server, -1);
            this.content = requireNonNull(content, "content").asReadOnly();
        }

        /**
         * Returns the borrowed, read-only serialized bytes.
         */
        public ByteBuf content() {
            return content;
        }
    }

    /**
     * An HTTP/2 DATA observation.
     */
    public static final class Data extends TrafficLogEvent {

        private final ByteBuf content;
        private final int padding;
        private final boolean endStream;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public Data(Channel channel, boolean server, int streamId, ByteBuf content, int padding,
                    boolean endStream) {
            super(channel, server, streamId);
            this.content = requireNonNull(content, "content").asReadOnly();
            this.padding = padding;
            this.endStream = endStream;
        }

        /**
         * Returns the borrowed, read-only body bytes.
         */
        public ByteBuf content() {
            return content;
        }

        /**
         * Returns the padding length.
         */
        public int padding() {
            return padding;
        }

        /**
         * Returns whether the stream ends.
         */
        public boolean endStream() {
            return endStream;
        }
    }

    /**
     * An HTTP/2 HEADERS observation, before HPACK encoding or after decoding.
     */
    public static final class Headers extends TrafficLogEvent {

        private final HttpHeaders headers;
        private final int padding;
        private final boolean endStream;
        private final int streamDependency;
        private final short weight;
        private final boolean exclusive;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public Headers(Channel channel, boolean server, int streamId, Http2Headers headers, int padding,
                       boolean endStream, int streamDependency, short weight, boolean exclusive) {
            super(channel, server, streamId);
            this.headers = snapshotHeaders(headers);
            this.padding = padding;
            this.endStream = endStream;
            this.streamDependency = streamDependency;
            this.weight = weight;
            this.exclusive = exclusive;
        }

        /**
         * Returns the immutable header fields.
         */
        public HttpHeaders headers() {
            return headers;
        }

        /**
         * Returns the padding length.
         */
        public int padding() {
            return padding;
        }

        /**
         * Returns whether the stream ends.
         */
        public boolean endStream() {
            return endStream;
        }

        /**
         * Returns the stream dependency, or -1 if priority was not specified.
         */
        public int streamDependency() {
            return streamDependency;
        }

        /**
         * Returns the priority weight, if specified.
         */
        public short weight() {
            return weight;
        }

        /**
         * Returns whether the priority dependency is exclusive.
         */
        public boolean exclusive() {
            return exclusive;
        }
    }

    /**
     * An HTTP/2 PRIORITY observation.
     */
    public static final class Priority extends TrafficLogEvent {

        private final int streamDependency;
        private final short weight;
        private final boolean exclusive;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public Priority(Channel channel, boolean server, int streamId, int streamDependency, short weight,
                        boolean exclusive) {
            super(channel, server, streamId);
            this.streamDependency = streamDependency;
            this.weight = weight;
            this.exclusive = exclusive;
        }

        /**
         * Returns the stream dependency.
         */
        public int streamDependency() {
            return streamDependency;
        }

        /**
         * Returns the priority weight.
         */
        public short weight() {
            return weight;
        }

        /**
         * Returns whether the dependency is exclusive.
         */
        public boolean exclusive() {
            return exclusive;
        }
    }

    /**
     * An HTTP/2 RST_STREAM observation.
     */
    public static final class Reset extends TrafficLogEvent {

        private final long errorCode;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public Reset(Channel channel, boolean server, int streamId, long errorCode) {
            super(channel, server, streamId);
            this.errorCode = errorCode;
        }

        /**
         * Returns the HTTP/2 error code.
         */
        public long errorCode() {
            return errorCode;
        }
    }

    /**
     * An HTTP/2 SETTINGS observation or acknowledgement.
     */
    public static final class Settings extends TrafficLogEvent {

        private final Map<Integer, Long> settings;
        private final boolean ack;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public Settings(Channel channel, boolean server, @Nullable Http2Settings settings, boolean ack) {
            super(channel, server, 0);
            this.settings = snapshotSettings(settings);
            this.ack = ack;
        }

        /**
         * Returns the immutable settings indexed by their numeric identifiers.
         */
        public Map<Integer, Long> settings() {
            return settings;
        }

        /**
         * Returns whether this is an acknowledgement.
         */
        public boolean ack() {
            return ack;
        }
    }

    /**
     * An HTTP/2 PING observation or acknowledgement.
     */
    public static final class Ping extends TrafficLogEvent {

        private final long data;
        private final boolean ack;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public Ping(Channel channel, boolean server, long data, boolean ack) {
            super(channel, server, 0);
            this.data = data;
            this.ack = ack;
        }

        /**
         * Returns the opaque ping data.
         */
        public long data() {
            return data;
        }

        /**
         * Returns whether this is an acknowledgement.
         */
        public boolean ack() {
            return ack;
        }
    }

    /**
     * An HTTP/2 PUSH_PROMISE observation.
     */
    public static final class PushPromise extends TrafficLogEvent {

        private final int promisedStreamId;
        private final HttpHeaders headers;
        private final int padding;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public PushPromise(Channel channel, boolean server, int streamId, int promisedStreamId,
                           Http2Headers headers, int padding) {
            super(channel, server, streamId);
            this.promisedStreamId = promisedStreamId;
            this.headers = snapshotHeaders(headers);
            this.padding = padding;
        }

        /**
         * Returns the promised stream ID.
         */
        public int promisedStreamId() {
            return promisedStreamId;
        }

        /**
         * Returns the immutable promised request headers.
         */
        public HttpHeaders headers() {
            return headers;
        }

        /**
         * Returns the padding length.
         */
        public int padding() {
            return padding;
        }
    }

    /**
     * An HTTP/2 GOAWAY observation.
     */
    public static final class GoAway extends TrafficLogEvent {

        private final int lastStreamId;
        private final long errorCode;
        private final ByteBuf debugData;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public GoAway(Channel channel, boolean server, int lastStreamId, long errorCode, ByteBuf debugData) {
            super(channel, server, 0);
            this.lastStreamId = lastStreamId;
            this.errorCode = errorCode;
            this.debugData = requireNonNull(debugData, "debugData").asReadOnly();
        }

        /**
         * Returns the last processed stream ID.
         */
        public int lastStreamId() {
            return lastStreamId;
        }

        /**
         * Returns the HTTP/2 error code.
         */
        public long errorCode() {
            return errorCode;
        }

        /**
         * Returns the borrowed, read-only debug bytes.
         */
        public ByteBuf debugData() {
            return debugData;
        }
    }

    /**
     * An HTTP/2 WINDOW_UPDATE observation on a stream or connection.
     */
    public static final class WindowUpdate extends TrafficLogEvent {

        private final int windowSizeIncrement;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public WindowUpdate(Channel channel, boolean server, int streamId, int windowSizeIncrement) {
            super(channel, server, streamId);
            this.windowSizeIncrement = windowSizeIncrement;
        }

        /**
         * Returns the window size increment.
         */
        public int windowSizeIncrement() {
            return windowSizeIncrement;
        }
    }

    /**
     * An unrecognized HTTP/2 frame observation.
     */
    public static final class Unknown extends TrafficLogEvent {

        private final int frameType;
        private final int flags;
        private final ByteBuf content;

        /**
         * Creates an event. Payload buffers are borrowed without retaining or copying them.
         */
        public Unknown(Channel channel, boolean server, int streamId, byte frameType, int flags,
                       ByteBuf content) {
            super(channel, server, streamId);
            this.frameType = frameType & 0xFF;
            this.flags = flags;
            this.content = requireNonNull(content, "content").asReadOnly();
        }

        /**
         * Returns the unsigned frame type.
         */
        public int frameType() {
            return frameType;
        }

        /**
         * Returns the frame flags.
         */
        public int flags() {
            return flags;
        }

        /**
         * Returns the borrowed, read-only frame bytes.
         */
        public ByteBuf content() {
            return content;
        }
    }
}
