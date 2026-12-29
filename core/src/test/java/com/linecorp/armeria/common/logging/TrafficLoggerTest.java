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

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import io.netty.channel.Channel;
import io.netty.channel.ChannelId;

class TrafficLoggerTest {

    @Test
    void samplingSelectsWholeStreamsInBothDirections() {
        final Logger logger =
                (Logger) LoggerFactory.getLogger("com.linecorp.armeria.logging.traffic.server.http2");
        final Level oldLevel = logger.getLevel();
        final boolean oldAdditive = logger.isAdditive();
        final ListAppender<ILoggingEvent> output = new ListAppender<>();
        output.start();
        logger.setLevel(Level.TRACE);
        logger.setAdditive(false);
        logger.addAppender(output);
        try {
            final TrafficLogger sampled = TrafficLogger.sampled(0.1);
            final List<Set<Integer>> selections = new ArrayList<>();
            for (String connectionId : new String[] { "first", "second" }) {
                final Channel channel = mock(Channel.class);
                final ChannelId id = mock(ChannelId.class);
                when(channel.id()).thenReturn(id);
                when(id.asLongText()).thenReturn(connectionId);
                final Set<Integer> selected = new HashSet<>();
                for (int streamId = 0; streamId < 1000; streamId++) {
                    final TrafficLogEvent event =
                            new TrafficLogEvent.WindowUpdate(channel, true, streamId, 100);
                    final int before = output.list.size();
                    sampled.log(event, true);
                    sampled.log(event, true);
                    sampled.log(event, false);
                    final int logged = output.list.size() - before;
                    assertThat(logged).isIn(0, 3);
                    if (logged != 0) {
                        selected.add(streamId);
                    }
                }
                assertThat(selected.size()).isBetween(50, 150);
                selections.add(selected);
            }
            assertThat(selections.get(0)).isNotEqualTo(selections.get(1));
        } finally {
            logger.detachAppender(output);
            logger.setLevel(oldLevel);
            logger.setAdditive(oldAdditive);
            output.stop();
        }
    }

    @Test
    void boundaryRatesUseNoopAndAlways() {
        assertThat(TrafficLogger.sampled(0)).isSameAs(TrafficLogger.noop());
        assertThat(TrafficLogger.sampled(1)).isSameAs(TrafficLogger.always());
    }

    @Test
    void rejectsInvalidRates() {
        for (double rate : new double[] { -0.1, 1.1, Double.NaN, Double.POSITIVE_INFINITY }) {
            assertThatThrownBy(() -> TrafficLogger.sampled(rate))
                    .isInstanceOf(IllegalArgumentException.class);
        }
    }
}
