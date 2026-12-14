/*
 *   Licensed to the Apache Software Foundation (ASF) under one
 *   or more contributor license agreements.  See the NOTICE file
 *   distributed with this work for additional information
 *   regarding copyright ownership.  The ASF licenses this file
 *   to you under the Apache License, Version 2.0 (the
 *   "License"); you may not use this file except in compliance
 *   with the License.  You may obtain a copy of the License at
 *
 *     http://www.apache.org/licenses/LICENSE-2.0
 *
 *   Unless required by applicable law or agreed to in writing,
 *   software distributed under the License is distributed on an
 *   "AS IS" BASIS, WITHOUT WARRANTIES OR CONDITIONS OF ANY
 *   KIND, either express or implied.  See the License for the
 *   specific language governing permissions and limitations
 *   under the License.
 *
 */
package org.apache.mina.filter.codec;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;

import org.apache.mina.core.buffer.IoBuffer;
import org.apache.mina.core.filterchain.IoFilter.NextFilter;
import org.apache.mina.core.session.DummySession;
import org.apache.mina.core.session.IdleStatus;
import org.apache.mina.core.session.IoSession;
import org.apache.mina.core.write.DefaultWriteRequest;
import org.apache.mina.core.write.WriteRequest;
import org.apache.mina.filter.FilterEvent;
import org.junit.jupiter.api.Test;

/**
 * Regression test: the codec filter's encoder/decoder outputs are static
 * ThreadLocals shared by every session using the thread. If the encoder (or a
 * downstream filter) fails after messages were queued, the queue must be
 * cleared before the filter returns — otherwise the next session encoded or
 * decoded on the same thread receives the previous session's messages
 * (cross-session data leakage).
 *
 * @author <a href="http://mina.apache.org">Apache MINA Project</a>
 */
public class ProtocolCodecFilterThreadLocalLeakTest {

    @Test
    public void testEncoderFailureDoesNotLeakIntoNextSession() throws Exception {
        // Session A: the encoder writes one message, then fails.
        ProtocolCodecFilter failingFilter = new ProtocolCodecFilter(new ProtocolEncoderAdapter() {
            @Override
            public void encode(IoSession session, Object message, ProtocolEncoderOutput out) throws Exception {
                out.write(IoBuffer.wrap("SECRET-A".getBytes()));
                throw new IllegalStateException("boom");
            }
        }, new NoopDecoder());

        CapturingNextFilter nextA = new CapturingNextFilter();

        try {
            failingFilter.filterWrite(nextA, new DummySession(), new DefaultWriteRequest("a"));
            fail("expected ProtocolEncoderException");
        } catch (ProtocolEncoderException e) {
            // expected
        }

        // Session B, same thread: a well-behaved encoder writes one message.
        ProtocolCodecFilter goodFilter = new ProtocolCodecFilter(new ProtocolEncoderAdapter() {
            @Override
            public void encode(IoSession session, Object message, ProtocolEncoderOutput out) throws Exception {
                out.write(IoBuffer.wrap("public-b".getBytes()));
            }
        }, new NoopDecoder());

        CapturingNextFilter nextB = new CapturingNextFilter();
        goodFilter.filterWrite(nextB, new DummySession(), new DefaultWriteRequest("b"));

        // Session B must see exactly its own message, not session A's leftover.
        assertEquals(1, nextB.writes.size(), "session A's encoded message leaked into session B's write");
        IoBuffer written = (IoBuffer) nextB.writes.get(0).getMessage();
        assertEquals("public-b", new String(written.array(), written.position(), written.remaining()));
    }

    @Test
    public void testDecoderErrorDoesNotLeakIntoNextSession() throws Exception {
        // Session A: the decoder emits one message, then an Error escapes
        // (Errors bypass the catch(Exception) recovery path).
        ProtocolCodecFilter failingFilter = new ProtocolCodecFilter(new NoopEncoder(), new ProtocolDecoderAdapter() {
            @Override
            public void decode(IoSession session, IoBuffer in, ProtocolDecoderOutput out) throws Exception {
                in.position(in.limit());
                out.write("SECRET-A");
                throw new LinkageError("boom");
            }
        });

        CapturingNextFilter nextA = new CapturingNextFilter();

        try {
            failingFilter.messageReceived(nextA, new DummySession(), IoBuffer.wrap(new byte[] { 1 }));
            fail("expected LinkageError");
        } catch (LinkageError e) {
            // expected
        }

        // Session B, same thread: a well-behaved decoder emits one message.
        ProtocolCodecFilter goodFilter = new ProtocolCodecFilter(new NoopEncoder(), new ProtocolDecoderAdapter() {
            @Override
            public void decode(IoSession session, IoBuffer in, ProtocolDecoderOutput out) throws Exception {
                in.position(in.limit());
                out.write("public-b");
            }
        });

        CapturingNextFilter nextB = new CapturingNextFilter();
        goodFilter.messageReceived(nextB, new DummySession(), IoBuffer.wrap(new byte[] { 2 }));

        assertEquals(1, nextB.received.size(), "session A's decoded message leaked into session B's handler");
        assertEquals("public-b", nextB.received.get(0));
        assertTrue(nextA.received.isEmpty());
    }

    private static class NoopEncoder extends ProtocolEncoderAdapter {
        @Override
        public void encode(IoSession session, Object message, ProtocolEncoderOutput out) throws Exception {
            // Do nothing
        }
    }

    private static class NoopDecoder extends ProtocolDecoderAdapter {
        @Override
        public void decode(IoSession session, IoBuffer in, ProtocolDecoderOutput out) throws Exception {
            in.position(in.limit());
        }
    }

    private static class CapturingNextFilter implements NextFilter {
        final List<Object> received = new ArrayList<>();

        final List<WriteRequest> writes = new ArrayList<>();

        @Override
        public void sessionCreated(IoSession session) {
        }

        @Override
        public void sessionOpened(IoSession session) {
        }

        @Override
        public void sessionClosed(IoSession session) {
        }

        @Override
        public void sessionIdle(IoSession session, IdleStatus status) {
        }

        @Override
        public void exceptionCaught(IoSession session, Throwable cause) {
        }

        @Override
        public void inputClosed(IoSession session) {
        }

        @Override
        public void messageReceived(IoSession session, Object message) {
            received.add(message);
        }

        @Override
        public void messageSent(IoSession session, WriteRequest writeRequest) {
        }

        @Override
        public void filterWrite(IoSession session, WriteRequest writeRequest) {
            writes.add(writeRequest);
        }

        @Override
        public void filterClose(IoSession session) {
        }

        @Override
        public void event(IoSession session, FilterEvent event) {
        }
    }
}
