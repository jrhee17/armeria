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

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.net.InetSocketAddress;
import java.nio.ReadOnlyBufferException;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.DefaultChannelId;
import io.netty.handler.codec.http2.DefaultHttp2Headers;
import io.netty.handler.codec.http2.Http2Headers;
import io.netty.handler.codec.http2.Http2Settings;

class TrafficLogEventTest {

    @Test
    void rawPayloadIsBorrowedAndCannotModifyTransportBytes() {
        final Channel channel = channel();
        final ByteBuf content = Unpooled.copiedBuffer("HTTP/1.1", StandardCharsets.UTF_8);
        try {
            final TrafficLogEvent.RawHttp event = new TrafficLogEvent.RawHttp(channel, true, content);
            assertThat(event.connectionId()).isEqualTo(channel.id().asLongText());
            assertThat(event.peerAddress()).isEqualTo(channel.remoteAddress());
            assertThat(event.transportRequestId().isPresent()).isFalse();
            assertThat(event.content().isReadOnly()).isTrue();
            assertThatThrownBy(() -> event.content().setByte(0, 'X'))
                    .isInstanceOf(ReadOnlyBufferException.class);
            event.content().readByte();
            assertThat(content.readerIndex()).isZero();
            assertThat(content.refCnt()).isEqualTo(1);
        } finally {
            content.release();
        }
    }

    @Test
    void headersAndSettingsAreIndependentImmutableSnapshots() {
        final Channel channel = channel();
        final Http2Headers headers = new DefaultHttp2Headers().status("200");
        final TrafficLogEvent.Headers event = new TrafficLogEvent.Headers(
                channel, true, 3, headers, 0, true, -1, (short) 0, false);
        headers.status("500");
        assertThat(event.headers().get(":status")).isEqualTo("200");

        final Http2Settings settings = new Http2Settings().initialWindowSize(100);
        final TrafficLogEvent.Settings connection =
                new TrafficLogEvent.Settings(channel, true, settings, false);
        settings.initialWindowSize(200);
        assertThat(connection.transportRequestId().getAsInt()).isZero();
        assertThat(connection.settings()).containsEntry(4, 100L);
        assertThatThrownBy(() -> connection.settings().put(4, 300L))
                .isInstanceOf(UnsupportedOperationException.class);
    }

    private static Channel channel() {
        final Channel channel = mock(Channel.class);
        when(channel.id()).thenReturn(DefaultChannelId.newInstance());
        when(channel.remoteAddress()).thenReturn(new InetSocketAddress("127.0.0.1", 8080));
        return channel;
    }
}
