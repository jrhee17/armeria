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
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.verifyNoInteractions;
import static org.mockito.Mockito.verifyNoMoreInteractions;
import static org.mockito.Mockito.when;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.linecorp.armeria.common.logging.TrafficLogEvent;
import com.linecorp.armeria.common.logging.TrafficLogger;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import io.netty.channel.Channel;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelPromise;
import io.netty.channel.DefaultChannelId;

class TrafficLoggingHandlerTest {

    @Test
    void noopForwardsBytesWithoutCreatingEvents() throws Exception {
        final TrafficLoggingHandler handler = new TrafficLoggingHandler(true, TrafficLogger.noop());
        final ChannelHandlerContext ctx = mock(ChannelHandlerContext.class);
        final ChannelPromise promise = mock(ChannelPromise.class);
        final ByteBuf data = mock(ByteBuf.class);

        handler.channelRead(ctx, data);
        handler.write(ctx, data, promise);

        verify(ctx).fireChannelRead(data);
        verify(ctx).write(data, promise);
        verifyNoMoreInteractions(ctx);
        verifyNoInteractions(data);
    }

    @Test
    void activeLoggerReceivesEmptyChunks() throws Exception {
        final List<Boolean> requests = new ArrayList<>();
        final TrafficLogger logger = (event, request) -> {
            assertThat(event).isInstanceOf(TrafficLogEvent.RawHttp.class);
            assertThat(((TrafficLogEvent.RawHttp) event).content().readableBytes()).isZero();
            requests.add(request);
        };
        final TrafficLoggingHandler handler = new TrafficLoggingHandler(true, logger);
        final ChannelHandlerContext ctx = mock(ChannelHandlerContext.class);
        final Channel channel = mock(Channel.class);
        when(ctx.channel()).thenReturn(channel);
        when(channel.id()).thenReturn(DefaultChannelId.newInstance());

        handler.channelRead(ctx, Unpooled.EMPTY_BUFFER);
        handler.write(ctx, Unpooled.EMPTY_BUFFER, mock(ChannelPromise.class));

        assertThat(requests).containsExactly(true, false);
    }
}
