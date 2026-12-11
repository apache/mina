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
package org.apache.mina.filter.ssl;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.net.InetSocketAddress;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.LinkedBlockingQueue;
import java.util.concurrent.TimeUnit;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLEngine;
import javax.net.ssl.SSLEngineResult;
import javax.net.ssl.TrustManagerFactory;

import org.apache.mina.core.buffer.IoBuffer;
import org.apache.mina.core.filterchain.IoFilterAdapter;
import org.apache.mina.core.service.IoHandlerAdapter;
import org.apache.mina.core.session.DummySession;
import org.apache.mina.core.session.IoSession;
import org.apache.mina.core.write.WriteRequest;
import org.apache.mina.filter.FilterEvent;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * Tests that the {@link SslFilter} forwards the message and the event which
 * result from a SSLEngine task run by its executor, without waiting for more
 * data from the peer.
 * <p>
 * The peer is a SSLEngine, so that the test decides which TLS records the
 * filter receives together.
 *
 * @author <a href="http://mina.apache.org">Apache MINA Project</a>
 */
public class SslFilterAsyncTaskTest {
    private static final byte[] MESSAGE = "message".getBytes(StandardCharsets.US_ASCII);

    private static final ByteBuffer EMPTY = ByteBuffer.allocate(0);

    /** The time to wait for the filter, in seconds */
    private static final long TIMEOUT = 5L;

    private final BlockingQueue<IoBuffer> written = new LinkedBlockingQueue<>();

    private final BlockingQueue<Object> received = new LinkedBlockingQueue<>();

    private final CountDownLatch secured = new CountDownLatch(1);

    private DummySession session;

    private SslFilter sslFilter;

    private SSLEngine client;

    private IoBuffer clientIn;

    private IoBuffer clientOut;

    @BeforeEach
    public void setUp() throws Exception {
        SSLContext sslContext = createSSLContext();

        session = new DummySession();
        // The filter creates its SSLEngine from the address of the peer
        session.setRemoteAddress(InetSocketAddress.createUnresolved("localhost", 0));
        session.setHandler(new IoHandlerAdapter() {
            @Override
            public void messageReceived(IoSession session, Object message) {
                received.add(message);
            }

            @Override
            public void event(IoSession session, FilterEvent event) {
                if (event == SslEvent.SECURED) {
                    secured.countDown();
                }
            }
        });
        // Stands for the transport, and keeps the handshake messages written by the filter
        session.getFilterChain().addLast("peer", new IoFilterAdapter() {
            @Override
            public void filterWrite(NextFilter nextFilter, IoSession session, WriteRequest writeRequest) {
                written.add((IoBuffer) writeRequest.getMessage());
            }
        });

        sslFilter = new SslFilter(sslContext);
        // The client Certificate message is processed by a SSLEngine task
        sslFilter.setNeedClientAuth(true);

        client = sslContext.createSSLEngine();
        client.setUseClientMode(true);
        clientIn = IoBuffer.allocate(client.getSession().getPacketBufferSize()).setAutoExpand(true);
        clientOut = IoBuffer.allocate(0);
    }

    /**
     * With TLS 1.3, the handshake of the client is completed once it has sent
     * its Finished message: the filter receives the first message along with
     * the last handshake messages, which it processes in a SSLEngine task.
     * <p>
     * With TLS 1.2, the client waits for the Finished message of the server:
     * the filter receives the first message on its own, whatever runs the tasks.
     */
    @Timeout(15)
    @ParameterizedTest
    @ValueSource(strings = { "TLSv1.2", "TLSv1.3" })
    public void shouldReceiveMessageSentRightAfterHandshake(String protocol) throws Exception {
        sslFilter.setEnabledProtocols(protocol);
        client.setEnabledProtocols(new String[] { protocol });
        session.getFilterChain().addLast("sslFilter", sslFilter);

        handshake();
        wrap(ByteBuffer.wrap(MESSAGE));
        flush();

        assertEquals(IoBuffer.wrap(MESSAGE), received.poll(TIMEOUT, TimeUnit.SECONDS),
                "The message sent right after the handshake has not been received");
        assertTrue(secured.await(TIMEOUT, TimeUnit.SECONDS), "The SECURED event has not been received");
        assertEquals(protocol, client.getSession().getProtocol());
    }

    /**
     * Does the client handshake. The handshake messages are only sent to the
     * filter when the client has to wait for the server.
     */
    private void handshake() throws Exception {
        client.beginHandshake();

        while (true) {
            switch (client.getHandshakeStatus()) {
                case NEED_WRAP:
                    wrap(EMPTY);
                    break;

                case NEED_UNWRAP:
                    flush();
                    unwrap();
                    break;

                case NEED_TASK:
                    client.getDelegatedTask().run();
                    break;

                default:
                    return;
            }
        }
    }

    private void wrap(ByteBuffer source) throws Exception {
        clientOut.expand(client.getSession().getPacketBufferSize());
        client.wrap(source, clientOut.buf());
    }

    private void unwrap() throws Exception {
        ByteBuffer application = ByteBuffer.allocate(client.getSession().getApplicationBufferSize());

        clientIn.flip();
        SSLEngineResult result = client.unwrap(clientIn.buf(), application);
        clientIn.compact();

        if (result.getStatus() == SSLEngineResult.Status.BUFFER_UNDERFLOW) {
            IoBuffer handshakeMessage = written.poll(TIMEOUT, TimeUnit.SECONDS);
            assertNotNull(handshakeMessage, "No handshake message has been written by the filter");
            clientIn.put(handshakeMessage);
        }
    }

    private void flush() {
        if (clientOut.position() > 0) {
            session.getFilterChain().fireMessageReceived(clientOut.flip());
            clientOut = IoBuffer.allocate(0);
        }
    }

    private static SSLContext createSSLContext() throws Exception {
        char[] password = "password".toCharArray();

        KeyStore keyStore = KeyStore.getInstance("JKS");
        keyStore.load(SslFilterAsyncTaskTest.class.getResourceAsStream("keystore.jks"), password);

        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(keyStore, password);

        KeyStore trustStore = KeyStore.getInstance("JKS");
        trustStore.load(SslFilterAsyncTaskTest.class.getResourceAsStream("truststore.jks"), password);

        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(trustStore);

        SSLContext sslContext = SSLContext.getInstance("TLS");
        sslContext.init(kmf.getKeyManagers(), tmf.getTrustManagers(), null);

        return sslContext;
    }
}
