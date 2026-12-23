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

import static org.assertj.core.api.Assertions.assertThat;

import java.lang.reflect.Method;
import java.lang.reflect.ParameterizedType;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import com.google.common.collect.ImmutableList;
import com.google.common.collect.ImmutableSet;

import com.linecorp.armeria.common.AggregatedHttpRequest;
import com.linecorp.armeria.common.DependencyInjector;
import com.linecorp.armeria.common.HttpMethod;
import com.linecorp.armeria.common.HttpRequest;
import com.linecorp.armeria.common.MediaType;
import com.linecorp.armeria.common.QueryParams;
import com.linecorp.armeria.common.RequestHeaders;
import com.linecorp.armeria.common.annotation.Nullable;
import com.linecorp.armeria.common.multipart.Multipart;
import com.linecorp.armeria.common.multipart.MultipartFile;
import com.linecorp.armeria.internal.server.annotation.AggregationPlan.AggregationRequirement;
import com.linecorp.armeria.internal.server.annotation.AggregationPlan.AggregationType;
import com.linecorp.armeria.internal.server.annotation.AnnotatedValueResolver.RequestObjectResolvers;
import com.linecorp.armeria.server.ServiceRequestContext;
import com.linecorp.armeria.server.annotation.Header;
import com.linecorp.armeria.server.annotation.Param;
import com.linecorp.armeria.server.annotation.Part;
import com.linecorp.armeria.server.annotation.RequestConverter;
import com.linecorp.armeria.server.annotation.RequestConverterFunction;
import com.linecorp.armeria.server.annotation.RequestObject;

class AggregationPlanTest {

    @ParameterizedTest
    @CsvSource({
            "streaming, NONE, NONE, NONE",
            "raw, AGGREGATE, AGGREGATE, AGGREGATE",
            "param, NONE, AGGREGATE, MULTIPART",
            "queryParams, NONE, AGGREGATE, MULTIPART",
            "pathParam, NONE, NONE, NONE",
            "part, NONE, NONE, MULTIPART",
            "file, NONE, NONE, MULTIPART",
            "rawAndParam, AGGREGATE, AGGREGATE, CONFLICT",
            "paramAndRaw, AGGREGATE, AGGREGATE, CONFLICT",
            "rawAndFile, AGGREGATE, AGGREGATE, CONFLICT",
            "headersBean, NONE, NONE, NONE",
            "nestedBean, NONE, NONE, MULTIPART",
            "nestedConflict, AGGREGATE, AGGREGATE, CONFLICT",
            "plainObject, AGGREGATE, AGGREGATE, AGGREGATE",
            "customConverter, AGGREGATE, AGGREGATE, AGGREGATE",
            "nestedConverter, AGGREGATE, AGGREGATE, AGGREGATE",
            "beanClassConverter, AGGREGATE, AGGREGATE, AGGREGATE"
    })
    void resolverRequirements(String methodName, AggregationType other,
                              AggregationType form, AggregationType multipart) {
        final AggregationPlan plan = AggregationPlan.from(resolvers(methodName));
        assertThat(plan.aggregationType(RequestHeaders.of(HttpMethod.POST, "/"))).isEqualTo(other);
        assertThat(plan.aggregationType(headers(MediaType.JSON))).isEqualTo(other);
        assertThat(plan.aggregationType(headers(MediaType.FORM_DATA))).isEqualTo(form);
        assertThat(plan.aggregationType(headers(MediaType.FORM_DATA.withParameter("charset", "UTF-8"))))
                .isEqualTo(form);
        assertThat(plan.aggregationType(headers(MediaType.MULTIPART_FORM_DATA)))
                .isEqualTo(multipart);
        assertThat(plan.aggregationType(headers(
                MediaType.MULTIPART_FORM_DATA.withParameter("boundary", "boundary"))))
                .isEqualTo(multipart);
        // Other multipart subtypes do not use the form-data parser.
        assertThat(plan.aggregationType(headers(MediaType.parse("multipart/mixed; boundary=boundary"))))
                .isEqualTo(other);
    }

    @Test
    void noResolvers() {
        final AggregationPlan plan = AggregationPlan.from(ImmutableList.of());
        assertThat(plan.aggregationType(headers(MediaType.JSON))).isEqualTo(AggregationType.NONE);
        assertThat(plan.aggregationType(headers(MediaType.FORM_DATA))).isEqualTo(AggregationType.NONE);
        assertThat(plan.aggregationType(headers(MediaType.MULTIPART_FORM_DATA)))
                .isEqualTo(AggregationType.NONE);
    }

    @Test
    void conflictIsIndependentOfResolverOrder() {
        final List<AnnotatedValueResolver> resolvers = new ArrayList<>(resolvers("nestedConflict"));
        final AggregationPlan before = AggregationPlan.from(resolvers);
        Collections.reverse(resolvers);
        final AggregationPlan after = AggregationPlan.from(resolvers);
        assertThat(before.aggregationType(headers(MediaType.MULTIPART_FORM_DATA)))
                .isEqualTo(AggregationType.CONFLICT);
        assertThat(after.aggregationType(headers(MediaType.MULTIPART_FORM_DATA)))
                .isEqualTo(AggregationType.CONFLICT);

        // The plan captures its source resolvers at setup.
        resolvers.clear();
        assertThat(after.aggregationType(headers(MediaType.MULTIPART_FORM_DATA)))
                .isEqualTo(AggregationType.CONFLICT);
    }

    @Test
    void programmaticConverterRequiresRawBody() {
        final AggregationPlan plan = AggregationPlan.from(resolvers(
                "headersBean", ImmutableList.of(new FallthroughConverter())));
        assertThat(plan.aggregationType(headers(MediaType.JSON))).isEqualTo(AggregationType.AGGREGATE);
        assertThat(plan.aggregationType(headers(MediaType.MULTIPART_FORM_DATA)))
                .isEqualTo(AggregationType.AGGREGATE);
    }

    @Test
    void converterAnnotationsDoNotLeakToSiblingParameters() {
        final Method method = serviceMethod("converterScopes");
        final RequestObjectResolvers objectResolvers = AnnotatedValueResolver.toRequestObjectResolvers(
                ImmutableList.of(), method);
        try (DependencyInjector injector = DependencyInjector.ofReflective()) {
            final List<AnnotatedValueResolver> resolvers = AnnotatedValueResolver.ofServiceMethod(
                    method, ImmutableSet.of(), objectResolvers, false, injector, null);
            assertThat(resolvers.get(0).aggregationRequirements())
                    .containsExactly(AggregationRequirement.RAW_BODY);
            assertThat(resolvers.get(1).aggregationRequirements()).isEmpty();
            assertThat(objectResolvers.hasCustomConverters()).isFalse();
        }
    }

    private static RequestHeaders headers(MediaType contentType) {
        return RequestHeaders.builder(HttpMethod.POST, "/").contentType(contentType).build();
    }

    private static List<AnnotatedValueResolver> resolvers(String methodName) {
        return resolvers(methodName, ImmutableList.of());
    }

    private static List<AnnotatedValueResolver> resolvers(
            String methodName, List<RequestConverterFunction> converters) {
        final Method method = serviceMethod(methodName);
        try (DependencyInjector injector = DependencyInjector.ofReflective()) {
            return AnnotatedValueResolver.collectAll(
                    AnnotatedValueResolver.ofServiceMethod(
                            method, ImmutableSet.of("path"),
                            AnnotatedValueResolver.toRequestObjectResolvers(converters, method),
                            false, injector, null));
        }
    }

    private static Method serviceMethod(String methodName) {
        return Arrays.stream(Service.class.getDeclaredMethods())
                     .filter(candidate -> candidate.getName().equals(methodName))
                     .findFirst().get();
    }

    private static final class Service {

        void streaming(HttpRequest request, Multipart multipart) {}

        void raw(AggregatedHttpRequest request) {}

        void param(@Param("value") String value) {}

        void queryParams(QueryParams params) {}

        void pathParam(@Param("path") String path) {}

        void part(@Part("value") String value) {}

        void file(@Param("file") MultipartFile file) {}

        void rawAndParam(AggregatedHttpRequest request, @Param("value") String value) {}

        void paramAndRaw(@Param("value") String value, AggregatedHttpRequest request) {}

        void rawAndFile(AggregatedHttpRequest request, @Part("file") MultipartFile file) {}

        void headersBean(@RequestObject HeadersBean bean) {}

        void nestedBean(@RequestObject NestedBean bean) {}

        void nestedConflict(@RequestObject NestedBean bean, AggregatedHttpRequest request) {}

        void plainObject(@RequestObject PlainObject object) {}

        void customConverter(@RequestConverter(FallthroughConverter.class) HeadersBean bean) {}

        void nestedConverter(@RequestObject ConvertedMemberBean bean) {}

        void beanClassConverter(@RequestObject BeanWithClassConverter bean) {}

        void converterScopes(@RequestConverter(FallthroughConverter.class) HeadersBean converted,
                             @RequestObject HeadersBean unconverted) {}
    }

    static final class HeadersBean {

        @Header("name")
        String name;
    }

    static final class NestedBean {

        @RequestObject
        FieldBean field;

        NestedBean(@Part("constructorFile") MultipartFile file) {}

        void files(@Part("methodFile") MultipartFile file) {}
    }

    static final class FieldBean {

        @Param("fieldFile")
        MultipartFile file;
    }

    static final class PlainObject {

        private String name;
    }

    static final class ConvertedMemberBean {

        @RequestConverter(FallthroughConverter.class)
        HeadersBean member;
    }

    @RequestConverter(FallthroughConverter.class)
    static final class BeanWithClassConverter {

        @RequestObject
        HeadersBean member;
    }

    public static final class FallthroughConverter implements RequestConverterFunction {

        @Override
        public Object convertRequest(ServiceRequestContext ctx, AggregatedHttpRequest request,
                                     Class<?> expectedResultType,
                                     @Nullable ParameterizedType expectedParameterizedResultType) {
            return RequestConverterFunction.fallthrough();
        }
    }
}
