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

package org.apache.mina.filter.firewall;

import java.lang.reflect.Field;
import java.net.InetSocketAddress;
import java.util.Map;
import java.util.concurrent.atomic.AtomicInteger;
 
import org.apache.mina.core.filterchain.IoFilter.NextFilter;

import org.apache.mina.core.session.DummySession;
import org.apache.mina.core.session.IdleStatus;
import org.apache.mina.core.session.IoSession;
import org.apache.mina.core.write.WriteRequest;
import org.apache.mina.filter.FilterEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * TODO Add documentation
 * 
 * @author <a href="http://mina.apache.org">Apache MINA Project</a>
 */
public class ConnectionThrottleFilterTest {
    private ConnectionThrottleFilter filter;

    private DummySession sessionOne;

    private DummySession sessionTwo;

    @BeforeEach
    public void setUp() throws Exception {
        filter = new ConnectionThrottleFilter();

        sessionOne = new DummySession();
        sessionOne.setRemoteAddress(new InetSocketAddress(1234));
        sessionTwo = new DummySession();
        sessionTwo.setRemoteAddress(new InetSocketAddress(1235));
    }

    @AfterEach
    public void tearDown() throws Exception {
        filter.destroy();
        filter = null;
    }

    @Test
    public void testGoodConnection() {
        filter.setAllowedInterval(100);
        filter.isConnectionOk(sessionOne);

        try {
            Thread.sleep(1000);
        } catch (InterruptedException e) {
            //e.printStackTrace();
        }

        boolean result = filter.isConnectionOk(sessionOne);
        assertTrue(result);
    }

    @Test
    public void testBadConnection() {
        filter.setAllowedInterval(1000);
        filter.isConnectionOk(sessionTwo);
        assertFalse(filter.isConnectionOk(sessionTwo));
    }

    @Test
    public void testExpiredEntriesAreSweptForever() throws Exception {
        // The cleanup thread sleeps 'allowedInterval' between sweeps; use a
        // short interval so the test observes several sweep cycles.
        ConnectionThrottleFilter shortFilter = new ConnectionThrottleFilter(100);

        try {
            shortFilter.isConnectionOk(sessionOne);
            assertEquals(1, clientsMap(shortFilter).size());

            // Entries expire after 'allowedInterval'; give the cleanup
            // thread several cycles to sweep them.
            long deadline = System.currentTimeMillis() + 5000;

            while ((System.currentTimeMillis() < deadline) && !clientsMap(shortFilter).isEmpty()) {
                Thread.sleep(50);
            }

            assertTrue(clientsMap(shortFilter).isEmpty(), "expired client entries were never removed");

            // And the sweeper must still be alive for later entries too
            Thread.sleep(150);
            shortFilter.isConnectionOk(sessionTwo);
            assertEquals(1, clientsMap(shortFilter).size());

            deadline = System.currentTimeMillis() + 5000;

            while ((System.currentTimeMillis() < deadline) && !clientsMap(shortFilter).isEmpty()) {
                Thread.sleep(50);
            }

            assertTrue(clientsMap(shortFilter).isEmpty(), "the cleanup thread stopped sweeping");
        } finally {
            shortFilter.destroy();
        }
    }

    @Test
    public void testThrottledSessionIsNotForwarded() throws Exception {
        filter.setAllowedInterval(1000);

        CountingNextFilter next = new CountingNextFilter();

        DummySession first = new DummySession();
        first.setRemoteAddress(new InetSocketAddress(4321));
        DummySession second = new DummySession();
        second.setRemoteAddress(new InetSocketAddress(4321));

        filter.sessionCreated(next, first);
        assertEquals(1, next.created.get());

        // Second connection from the same address within the interval:
        // rejected, and neither its creation nor its data may reach the
        // application.
        filter.sessionCreated(next, second);
        assertEquals(1, next.created.get());

        filter.messageReceived(next, second, "sneaked-in bytes");
        assertEquals(0, next.received.get());

        // The accepted session's traffic still flows.
        filter.messageReceived(next, first, "legitimate bytes");
        assertEquals(1, next.received.get());
    }

    @SuppressWarnings("unchecked")
    private static Map<String, Long> clientsMap(ConnectionThrottleFilter filter) throws Exception {
        Field field = ConnectionThrottleFilter.class.getDeclaredField("clients");
        field.setAccessible(true);
        return (Map<String, Long>) field.get(filter);
    }

    private static class CountingNextFilter implements NextFilter {
        final AtomicInteger created = new AtomicInteger();

        final AtomicInteger received = new AtomicInteger();

        @Override
        public void sessionCreated(IoSession session) {
            created.incrementAndGet();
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
            received.incrementAndGet();
        }

        @Override
        public void messageSent(IoSession session, WriteRequest writeRequest) {
        }

        @Override
        public void filterWrite(IoSession session, WriteRequest writeRequest) {
        }

        @Override
        public void filterClose(IoSession session) {
        }

        @Override
        public void event(IoSession session, FilterEvent event) {
        }
    }
}
