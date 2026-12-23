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

import static com.linecorp.armeria.internal.server.annotation.AggregationPlan.AggregationType.AGGREGATE;
import static com.linecorp.armeria.internal.server.annotation.AggregationPlan.AggregationType.MULTIPART;
import static com.linecorp.armeria.internal.server.annotation.AggregationPlan.AggregationType.NONE;

import java.util.EnumSet;
import java.util.List;
import java.util.Set;
import java.util.function.Predicate;

import com.linecorp.armeria.common.MediaType;
import com.linecorp.armeria.common.RequestHeaders;

final class AggregationPlan {

    enum AggregationType {
        NONE,
        AGGREGATE,
        MULTIPART,
        CONFLICT;

        AggregationType merge(AggregationType other) {
            if (this == NONE) {
                return other;
            }
            if (other == NONE || this == other) {
                return this;
            }
            return CONFLICT;
        }
    }

    enum AggregationRequirement {
        RAW_BODY(headers -> true, AGGREGATE),
        FORM_DATA(headers -> hasContentType(headers, MediaType.FORM_DATA), AGGREGATE),
        MULTIPART_FORM(headers -> hasContentType(headers, MediaType.MULTIPART_FORM_DATA), MULTIPART);

        private final Predicate<RequestHeaders> condition;
        private final AggregationType aggregationType;

        AggregationRequirement(Predicate<RequestHeaders> condition, AggregationType aggregationType) {
            this.condition = condition;
            this.aggregationType = aggregationType;
        }

        AggregationType evaluate(RequestHeaders headers) {
            return condition.test(headers) ? aggregationType : NONE;
        }

        private static boolean hasContentType(RequestHeaders headers, MediaType expectedContentType) {
            final MediaType contentType = headers.contentType();
            return contentType != null && contentType.belongsTo(expectedContentType);
        }
    }

    static AggregationPlan from(List<AnnotatedValueResolver> allResolvers) {
        final Set<AggregationRequirement> requirements = EnumSet.noneOf(AggregationRequirement.class);
        for (AnnotatedValueResolver resolver : allResolvers) {
            requirements.addAll(resolver.aggregationRequirements());
        }
        return new AggregationPlan(requirements);
    }

    private final Set<AggregationRequirement> requirements;

    private AggregationPlan(Set<AggregationRequirement> requirements) {
        this.requirements = requirements;
    }

    AggregationType aggregationType(RequestHeaders headers) {
        AggregationType aggregationType = NONE;
        for (AggregationRequirement requirement : requirements) {
            aggregationType = aggregationType.merge(requirement.evaluate(headers));
        }
        return aggregationType;
    }
}
