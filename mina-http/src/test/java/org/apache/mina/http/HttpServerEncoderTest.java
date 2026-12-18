/*
 *  Licensed to the Apache Software Foundation (ASF) under one
 *  or more contributor license agreements.  See the NOTICE file
 *  distributed with this work for additional information
 *  regarding copyright ownership.  The ASF licenses this file
 *  to you under the Apache License, Version 2.0 (the
 *  "License"); you may not use this file except in compliance
 *  with the License.  You may obtain a copy of the License at
 *
 *    http://www.apache.org/licenses/LICENSE-2.0
 *
 *  Unless required by applicable law or agreed to in writing,
 *  software distributed under the License is distributed on an
 *  "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *  KIND, either express or implied.  See the License for the
 *  specific language governing permissions and limitations
 *  under the License.
 *
 */
package org.apache.mina.http;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.charset.StandardCharsets;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Queue;

import org.apache.mina.core.buffer.IoBuffer;
import org.apache.mina.core.session.DummySession;
import org.apache.mina.core.session.IoSession;
import org.apache.mina.filter.codec.AbstractProtocolEncoderOutput;
import org.apache.mina.filter.codec.ProtocolEncoder;
import org.apache.mina.filter.codec.ProtocolEncoderException;
import org.apache.mina.http.api.DefaultHttpResponse;
import org.apache.mina.http.api.HttpResponse;
import org.apache.mina.http.api.HttpStatus;
import org.apache.mina.http.api.HttpVersion;
import org.junit.jupiter.api.Test;

public class HttpServerEncoderTest {
    private static final ProtocolEncoder encoder = new HttpServerEncoder();

    private static IoSession session = new DummySession();

    protected static class ProtocolEncoderQueue extends AbstractProtocolEncoderOutput {
        public Queue<Object> getQueue() {
            return this.messageQueue;
        }
    }

    private static HttpResponse response(Map<String, String> headers) {
        return new DefaultHttpResponse(HttpVersion.HTTP_1_1, HttpStatus.SUCCESS_OK, headers);
    }

    private static String encodeToString(Map<String, String> headers) throws Exception {
        ProtocolEncoderQueue out = new ProtocolEncoderQueue();
        encoder.encode(session, response(headers), out);
        assertEquals(1, out.getQueue().size());
        IoBuffer buf = (IoBuffer) out.getQueue().poll();
        byte[] bytes = new byte[buf.remaining()];
        buf.get(bytes);
        return new String(bytes, StandardCharsets.UTF_8);
    }

    @Test
    public void testPlainHeaderIsEncoded() throws Exception {
        Map<String, String> headers = new LinkedHashMap<>();
        headers.put("Location", "/index.html");
        String encoded = encodeToString(headers);
        assertTrue(encoded.contains("Location: /index.html\r\n"));
    }

    @Test
    public void testHeaderValueWithCrLfIsRejected() throws Exception {
        assertThrows(
            ProtocolEncoderException.class, () -> {
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Location", "/\r\nSet-Cookie: injected=1");
                encodeToString(headers);
            });
    }

    @Test
    public void testHeaderValueWithBareLfIsRejected() throws Exception {
        assertThrows(
            ProtocolEncoderException.class, () -> {
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("Location", "/\nSet-Cookie: injected=1");
                encodeToString(headers);
            });
    }

    @Test
    public void testHeaderNameWithCrLfIsRejected() throws Exception {
        assertThrows(
            ProtocolEncoderException.class, () -> {
                Map<String, String> headers = new LinkedHashMap<>();
                headers.put("X-A\r\nX-B", "1");
                encodeToString(headers);
            });
    }
}
