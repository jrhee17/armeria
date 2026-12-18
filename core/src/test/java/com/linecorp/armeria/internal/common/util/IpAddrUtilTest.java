/*
 * Copyright 2024 LINE Corporation
 *
 * LINE Corporation licenses this file to you under the Apache License,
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

package com.linecorp.armeria.internal.common.util;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.UnknownHostException;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

class IpAddrUtilTest {

    @CsvSource({
            "192.0.2.1, 192.0.2.1",
            "::, ::",
            "::1, ::1",
            "2001:0db8:0000:0000:0000:0000:0000:0001, 2001:db8::1",
            "[2001:db8::1], 2001:db8::1",
            "fe80::1%eth0, fe80::1",
            "::c000:201, ::c000:201",
            "2001:db8::ffff:c000:201, 2001:db8::ffff:c000:201",
            "::ffff:192.0.2.1, 192.0.2.1",
            "::ffff:c000:201, 192.0.2.1",
            "0:0:0:0:0:FFFF:C000:0201, 192.0.2.1",
            "[::ffff:192.0.2.1], 192.0.2.1",
            "::ffff:192.0.2.1%1, 192.0.2.1",
            "::ffff:0.0.0.0, 0.0.0.0",
            "::ffff:255.255.255.255, 255.255.255.255"
    })
    @ParameterizedTest
    void normalize(String ipAddr, String expected) {
        assertThat(IpAddrUtil.normalize(ipAddr)).isEqualTo(expected);
    }

    @NullSource
    @ValueSource(strings = { "", "example.com", "256.0.0.1", "2001:db8::gggg" })
    @ParameterizedTest
    void normalizeInvalidIpAddr(String ipAddr) {
        assertThat(IpAddrUtil.normalize(ipAddr)).isNull();
    }

    @Test
    void testIsCreatedWithIpAddressOnly() throws UnknownHostException {
        InetSocketAddress inetSocketAddress = new InetSocketAddress("foo.com", 8080);
        assertThat(IpAddrUtil.isCreatedWithIpAddressOnly(inetSocketAddress)).isFalse();

        inetSocketAddress = InetSocketAddress.createUnresolved("foo.com", 8080);
        assertThat(IpAddrUtil.isCreatedWithIpAddressOnly(inetSocketAddress)).isFalse();

        inetSocketAddress = new InetSocketAddress("1.2.3.4", 8080);
        assertThat(IpAddrUtil.isCreatedWithIpAddressOnly(inetSocketAddress)).isTrue();

        InetAddress inetAddress = InetAddress.getByName("1.2.3.4");
        inetSocketAddress = new InetSocketAddress(inetAddress, 8080);
        assertThat(IpAddrUtil.isCreatedWithIpAddressOnly(inetSocketAddress)).isTrue();

        inetAddress = InetAddress.getByName("0.0.0.0");
        inetSocketAddress = new InetSocketAddress(inetAddress, 8080);
        assertThat(IpAddrUtil.isCreatedWithIpAddressOnly(inetSocketAddress)).isTrue();

        inetAddress = InetAddress.getByName("::");
        inetSocketAddress = new InetSocketAddress(inetAddress, 8080);
        assertThat(IpAddrUtil.isCreatedWithIpAddressOnly(inetSocketAddress)).isTrue();

        inetAddress = InetAddress.getByAddress("foo.com", new byte[] { 1, 2, 3, 4 });
        inetSocketAddress = new InetSocketAddress(inetAddress, 8080);
        assertThat(IpAddrUtil.isCreatedWithIpAddressOnly(inetSocketAddress)).isFalse();
    }
}
