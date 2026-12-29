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

import java.net.SocketAddress;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.linecorp.armeria.client.ClientFactory;
import com.linecorp.armeria.client.ClientFactoryBuilder;
import com.linecorp.armeria.client.ClientRequestContextCaptor;
import com.linecorp.armeria.client.Clients;
import com.linecorp.armeria.client.WebClient;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.SessionProtocol;
import com.linecorp.armeria.common.annotation.Nullable;
import com.linecorp.armeria.server.Server;
import com.linecorp.armeria.server.ServerBuilder;

class TrafficLogTransportTest {

    @ParameterizedTest
    @CsvSource({ "true, H2C", "false, H2C", "true, H1C", "false, H1C" })
    void customLoggerReceivesRawAndFrameEvents(boolean serverSide, SessionProtocol protocol) {
        final AtomicBoolean requestsEnabled = new AtomicBoolean();
        final AtomicBoolean responsesEnabled = new AtomicBoolean(true);
        final List<Captured> events = new CopyOnWriteArrayList<>();
        final TrafficLogger trafficLogger = (event, request) -> {
            assertThat(event.isServer()).isEqualTo(serverSide);
            if (request ? requestsEnabled.get() : responsesEnabled.get()) {
                events.add(new Captured(event, request));
            }
        };
        final List<RequestLogAccess> serverLogs = new CopyOnWriteArrayList<>();
        final ServerBuilder serverBuilder = Server.builder().http(0).service("/echo", (ctx, req) -> {
            serverLogs.add(ctx.log());
            return HttpResponse.of(req.aggregate().thenApply(aggregated ->
                    HttpResponse.of("response:" + aggregated.contentUtf8())));
        });
        final ClientFactoryBuilder factoryBuilder = ClientFactory.builder().useHttp2Preface(true);
        if (serverSide) {
            serverBuilder.trafficLogger(trafficLogger);
        } else {
            factoryBuilder.trafficLogger(trafficLogger);
        }
        final Server server = serverBuilder.build();
        try (ClientFactory factory = factoryBuilder.build();
             ClientRequestContextCaptor captor = Clients.newContextCaptor()) {
            if (serverSide) {
                assertThat(server.config().trafficLogger()).isSameAs(trafficLogger);
            } else {
                assertThat(factory.options().trafficLogger()).isSameAs(trafficLogger);
            }
            server.start().join();
            final WebClient client = WebClient.builder(protocol.uriText() + "://127.0.0.1:" +
                                                       server.activeLocalPort()).factory(factory).build();
            assertThat(client.post("/echo", "first").aggregate().join().contentUtf8())
                    .isEqualTo("response:first");
            final RequestLog first = (serverSide ? serverLogs.get(0) : captor.get().log())
                    .whenComplete().join();
            assertThat(events).isNotEmpty().allSatisfy(event -> assertThat(event.request).isFalse());
            assertMetadata(events, first);
            assertThat(rawContent(events)).contains("response:first");
            if (protocol.isMultiplex()) {
                assertThat(events).anySatisfy(event -> {
                    assertThat(event.type).isEqualTo(TrafficLogEvent.Data.class);
                    assertThat(event.transportRequestId).isEqualTo(first.transportRequestId());
                    assertThat(event.content).contains("response:first");
                });
            } else {
                assertThat(events).allSatisfy(event ->
                        assertThat(event.type).isEqualTo(TrafficLogEvent.RawHttp.class));
            }

            events.clear();
            requestsEnabled.set(true);
            responsesEnabled.set(false);
            assertThat(client.post("/echo", "second").aggregate().join().contentUtf8())
                    .isEqualTo("response:second");
            final RequestLog second = (serverSide ? serverLogs.get(1) : captor.getAll().get(1).log())
                    .whenComplete().join();
            assertThat(second.channel()).isSameAs(first.channel());
            assertThat(second.transportRequestId()).isNotEqualTo(first.transportRequestId());
            assertThat(events).isNotEmpty().allSatisfy(event -> assertThat(event.request).isTrue());
            assertMetadata(events, second);
            assertThat(rawContent(events)).contains("second");
        } finally {
            server.stop().join();
        }
    }

    private static void assertMetadata(List<Captured> events, RequestLog log) {
        assertThat(log.channel()).isNotNull();
        assertThat(events).allSatisfy(event -> {
            assertThat(event.connectionId).isEqualTo(log.channel().id().asLongText());
            assertThat(event.peerAddress).isEqualTo(log.channel().remoteAddress());
            if (event.type == TrafficLogEvent.RawHttp.class) {
                assertThat(event.transportRequestId).isEqualTo(-1);
            }
        });
    }

    private static String rawContent(List<Captured> events) {
        return events.stream().filter(event -> event.type == TrafficLogEvent.RawHttp.class)
                     .map(event -> event.content).collect(Collectors.joining());
    }

    private static final class Captured {
        final Class<?> type;
        final String connectionId;
        @Nullable
        final SocketAddress peerAddress;
        final int transportRequestId;
        final boolean request;
        final String content;

        Captured(TrafficLogEvent event, boolean request) {
            type = event.getClass();
            connectionId = event.connectionId();
            peerAddress = event.peerAddress();
            transportRequestId = event.transportRequestId().orElse(-1);
            this.request = request;
            if (event instanceof TrafficLogEvent.RawHttp) {
                content = ((TrafficLogEvent.RawHttp) event).content().toString(StandardCharsets.UTF_8);
            } else if (event instanceof TrafficLogEvent.Data) {
                content = ((TrafficLogEvent.Data) event).content().toString(StandardCharsets.UTF_8);
            } else {
                content = "";
            }
        }
    }
}
