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

package com.linecorp.armeria.internal.server.annotation;

import static java.util.concurrent.TimeUnit.SECONDS;
import static org.assertj.core.api.Assertions.assertThat;

import java.io.File;
import java.io.IOException;
import java.lang.reflect.ParameterizedType;
import java.nio.charset.StandardCharsets;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.RegisterExtension;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

import com.google.common.io.Files;

import com.linecorp.armeria.common.AggregatedHttpRequest;
import com.linecorp.armeria.common.AggregatedHttpResponse;
import com.linecorp.armeria.common.ContentDisposition;
import com.linecorp.armeria.common.ExchangeType;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.HttpRequestWriter;
import com.linecorp.armeria.common.HttpResponse;
import com.linecorp.armeria.common.HttpStatus;
import com.linecorp.armeria.common.MediaType;
import com.linecorp.armeria.common.RequestHeaders;
import com.linecorp.armeria.common.ResponseHeaders;
import com.linecorp.armeria.common.annotation.Nullable;
import com.linecorp.armeria.common.multipart.BodyPart;
import com.linecorp.armeria.common.multipart.Multipart;
import com.linecorp.armeria.common.multipart.MultipartFile;
import com.linecorp.armeria.server.ServerBuilder;
import com.linecorp.armeria.server.ServiceRequestContext;
import com.linecorp.armeria.server.annotation.Blocking;
import com.linecorp.armeria.server.annotation.ExceptionHandlerFunction;
import com.linecorp.armeria.server.annotation.Header;
import com.linecorp.armeria.server.annotation.Param;
import com.linecorp.armeria.server.annotation.Part;
import com.linecorp.armeria.server.annotation.Post;
import com.linecorp.armeria.server.annotation.RequestConverter;
import com.linecorp.armeria.server.annotation.RequestConverterFunction;
import com.linecorp.armeria.server.annotation.RequestObject;
import com.linecorp.armeria.server.logging.LoggingService;
import com.linecorp.armeria.testing.junit5.server.ServerExtension;

class AnnotatedServiceAggregationTest {

    @RegisterExtension
    static final ServerExtension server = new ServerExtension() {
        @Override
        protected void configure(ServerBuilder sb) {
            sb.decorator(LoggingService.newDecorator());
            final ExceptionHandlerFunction handler = (ctx, req, cause) -> {
                if (cause instanceof IllegalArgumentException) {
                    return HttpResponse.of(HttpStatus.BAD_REQUEST, MediaType.PLAIN_TEXT_UTF_8,
                                           cause.getMessage());
                }
                return ExceptionHandlerFunction.fallthrough();
            };
            sb.annotatedService().exceptionHandlers(handler).build(new Service());
            sb.annotatedService().pathPrefix("/converted").exceptionHandlers(handler)
              .build(new ConvertedService());
        }
    };

    @Test
    void rawMultipartIsAggregated() {
        // The raw representation does not require a valid multipart body or boundary.
        final AggregatedHttpResponse response = server.blockingWebClient().execute(
                HttpRequest.of(HttpMethod.POST, "/raw", MediaType.MULTIPART_FORM_DATA, "raw multipart bytes"));
        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.contentUtf8()).isEqualTo("raw multipart bytes");
        assertThat(response.headers().get("exchange-type"))
                .isEqualTo(ExchangeType.RESPONSE_STREAMING.toString());
    }

    @ParameterizedTest
    @ValueSource(strings = { "/raw-param?value=uri", "/param-raw?value=uri", "/raw-file",
                             "/raw-bean", "/converted/bean" })
    void conflictingMultipartFailsBeforeBodyIsReceived(String path) throws Exception {
        final HttpRequestWriter request = HttpRequest.streaming(
                RequestHeaders.builder(HttpMethod.POST, path)
                              .contentType(MediaType.MULTIPART_FORM_DATA).build());
        try {
            // Leave the request open. No body parsing should start, even with a missing boundary.
            final AggregatedHttpResponse response = server.webClient().execute(request).aggregate()
                                                          .get(5, SECONDS);
            assertThat(response.status()).isEqualTo(HttpStatus.BAD_REQUEST);
            assertThat(response.contentUtf8()).isEqualTo(
                    "Incompatible request body requirements: raw aggregation and multipart parsing.");
        } finally {
            request.abort();
        }
    }

    @Test
    void conditionalConflictAllowsOtherContentTypes() {
        final AggregatedHttpResponse response = server.blockingWebClient().execute(
                HttpRequest.of(HttpMethod.POST, "/raw-file", MediaType.PLAIN_TEXT_UTF_8, "body"));
        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.contentUtf8()).isEqualTo("body");
    }

    @ParameterizedTest
    @ValueSource(strings = { "/raw-param", "/param-raw" })
    void rawAndFormRequirementsAgreeForUrlEncodedBody(String path) {
        final AggregatedHttpResponse response = server.blockingWebClient().execute(
                HttpRequest.of(HttpMethod.POST, path, MediaType.FORM_DATA, "value=body"));
        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.contentUtf8()).isEqualTo("value=body|body");
    }

    @Test
    void rawAndQueryRequirementsAgreeForJsonBody() {
        final AggregatedHttpResponse response = server.blockingWebClient().execute(
                HttpRequest.of(HttpMethod.POST, "/raw-param?value=uri", MediaType.JSON, "{}"));
        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.contentUtf8()).isEqualTo("{}|uri");
    }

    @Test
    void multipartBindsQueryAndFile() {
        final Multipart multipart = Multipart.of(
                BodyPart.of(ContentDisposition.of("form-data", "file", "test.txt"), "file contents"),
                BodyPart.of(ContentDisposition.of("form-data", "value"), "body"));
        final AggregatedHttpResponse response = server.blockingWebClient().execute(
                multipart.toHttpRequest("/query-file?value=uri"));
        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.contentUtf8()).isEqualTo("uri|test.txt");
    }

    @Test
    void nestedBeanRequirementsAndFilesAreCollected() {
        final Multipart multipart = Multipart.of(
                BodyPart.of(ContentDisposition.of("form-data", "value"), "title"),
                BodyPart.of(ContentDisposition.of("form-data", "file", "test.txt"), "field contents"),
                BodyPart.of(ContentDisposition.of("form-data", "otherFile", "other.txt"), "method contents"));
        final AggregatedHttpResponse response = server.blockingWebClient().execute(
                multipart.toHttpRequest("/bean"));
        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.contentUtf8()).isEqualTo("title|field contents|method contents");
    }

    @ParameterizedTest
    @ValueSource(strings = { "/query?value=uri", "/headers-bean" })
    void bindingsWithoutBodyRequirementRemainStreaming(String path) throws Exception {
        final HttpRequestWriter request = HttpRequest.streaming(
                RequestHeaders.builder(HttpMethod.POST, path).contentType(MediaType.JSON)
                              .add("name", "uri").build());
        try {
            final AggregatedHttpResponse response = server.webClient().execute(request).aggregate()
                                                          .get(5, SECONDS);
            assertThat(response.status()).isEqualTo(HttpStatus.OK);
            assertThat(response.contentUtf8()).isEqualTo("uri");
        } finally {
            request.abort();
        }
    }

    @Test
    void customConverterReceivesRawMultipart() {
        final AggregatedHttpResponse response = server.blockingWebClient().execute(
                HttpRequest.of(HttpMethod.POST, "/converted/raw", MediaType.MULTIPART_FORM_DATA, "raw body"));
        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.contentUtf8()).isEqualTo("converted:raw body");
    }

    @Test
    void classConverterDoesNotImposeRawAggregationOnPartBindings() {
        final Multipart multipart = Multipart.of(
                BodyPart.of(ContentDisposition.of("form-data", "value"), "body"));
        final AggregatedHttpResponse response = server.blockingWebClient().execute(
                multipart.toHttpRequest("/converted/part"));
        assertThat(response.status()).isEqualTo(HttpStatus.OK);
        assertThat(response.contentUtf8()).isEqualTo("body");
    }

    private static final class Service {

        @Post("/raw")
        public HttpResponse raw(AggregatedHttpRequest raw, HttpRequest request, ServiceRequestContext ctx) {
            assertThat(request).isSameAs(ctx.request());
            return HttpResponse.of(ResponseHeaders.of(HttpStatus.OK, "exchange-type", ctx.exchangeType()),
                                   raw.content());
        }

        @Post("/raw-param")
        public HttpResponse rawAndParam(AggregatedHttpRequest raw, @Param("value") String value) {
            return HttpResponse.of(raw.contentUtf8() + '|' + value);
        }

        @Post("/param-raw")
        public HttpResponse paramAndRaw(@Param("value") String value, AggregatedHttpRequest raw) {
            return rawAndParam(raw, value);
        }

        @Post("/raw-file")
        public HttpResponse rawAndFile(AggregatedHttpRequest raw, @Nullable @Part("file") MultipartFile file) {
            assertThat(file).isNull();
            return HttpResponse.of(raw.contentUtf8());
        }

        @Post("/raw-bean")
        public HttpResponse rawAndBean(AggregatedHttpRequest raw, @RequestObject FileBean bean) {
            throw new AssertionError("Conflicting requirements should be rejected before invocation");
        }

        @Post("/query-file")
        public HttpResponse queryAndFile(@Param("value") String value, @Part("file") MultipartFile file) {
            return HttpResponse.of(value + '|' + file.filename());
        }

        @Blocking
        @Post("/bean")
        public HttpResponse bean(@RequestObject NestedBean bean) throws IOException {
            final String fieldContent =
                    Files.asCharSource(bean.nested.file.file(), StandardCharsets.UTF_8).read();
            final String methodContent = Files.asCharSource(bean.other, StandardCharsets.UTF_8).read();
            return HttpResponse.of(bean.value + '|' + fieldContent + '|' + methodContent);
        }

        @Post("/query")
        public HttpResponse query(HttpRequest request, @Param("value") String value) {
            return HttpResponse.of(value);
        }

        @Post("/headers-bean")
        public HttpResponse headersBean(@RequestObject HeadersBean bean) {
            return HttpResponse.of(bean.name);
        }
    }

    static final class HeadersBean {

        @Header("name")
        String name;
    }

    static final class FileBean {

        @Param("file")
        MultipartFile file;
    }

    static final class NestedBean {

        final String value;

        @RequestObject
        FileBean nested;

        File other;

        NestedBean(@Param("value") String value) {
            this.value = value;
        }

        void setOther(@Part("otherFile") File other) {
            this.other = other;
        }
    }

    @RequestConverter(RawConverter.class)
    private static final class ConvertedService {

        @Post("/raw")
        public HttpResponse raw(@RequestObject String body) {
            return HttpResponse.of(body);
        }

        @Post("/bean")
        public HttpResponse bean(@RequestObject FileBean bean) {
            throw new AssertionError("Raw converter and parsed bean requirements conflict");
        }

        @Post("/part")
        public HttpResponse part(@Part("value") String value) {
            return HttpResponse.of(value);
        }
    }

    public static final class RawConverter implements RequestConverterFunction {

        @Override
        public Object convertRequest(ServiceRequestContext ctx, AggregatedHttpRequest request,
                                     Class<?> expectedResultType,
                                     @Nullable ParameterizedType expectedParameterizedResultType) {
            if (expectedResultType == String.class) {
                return "converted:" + request.contentUtf8();
            }
            return RequestConverterFunction.fallthrough();
        }
    }
}
