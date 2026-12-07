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
package org.apache.mina.transport.socket.nio;

import java.net.InetSocketAddress;

import org.apache.mina.core.RuntimeIoException;
import org.apache.mina.core.filterchain.IoFilterChain;
import org.apache.mina.core.filterchain.IoFilterChainBuilder;
import org.apache.mina.core.service.IoHandlerAdapter;
import org.apache.mina.util.AvailablePortFinder;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.fail;

/**
 * Tests that a datagram session whose filter chain could not be fully built
 * fails closed: the broken session must not be handed out, and it must not
 * stay in the session recycler where subsequent datagrams from the same peer
 * would be delivered to a partially-filtered session.
 *
 * @author <a href="http://mina.apache.org">Apache MINA Project</a>
 */
public class DatagramSessionInitFailureTest {

    @Test
    public void testSessionInitFailureIsFailClosed() throws Exception {
        NioDatagramAcceptor acceptor = new NioDatagramAcceptor();

        try {
            acceptor.setHandler(new IoHandlerAdapter());
            acceptor.setFilterChainBuilder(new IoFilterChainBuilder() {
                @Override
                public void buildFilterChain(IoFilterChain chain) throws Exception {
                    // Simulates e.g. a security filter whose onPreAdd/onPostAdd
                    // fails under a transient condition.
                    throw new IllegalStateException("simulated filter chain construction failure");
                }
            });

            int port = AvailablePortFinder.getNextAvailable();
            acceptor.bind(new InetSocketAddress(port));

            InetSocketAddress remoteAddress = new InetSocketAddress("127.0.0.1", 54321);

            try {
                acceptor.newSession(remoteAddress, acceptor.getLocalAddress());
                fail("Session creation must fail when the filter chain cannot be built");
            } catch (Exception e) {
                // Expected: the initialization failure must propagate instead of
                // being swallowed with a half-initialized session returned.
            }

            // The broken session must not have been left in the recycler.
            assertNull(acceptor.getSessionRecycler().recycle(remoteAddress, acceptor.getLocalAddress().getPort()));
        } finally {
            acceptor.dispose();
        }
    }
}
