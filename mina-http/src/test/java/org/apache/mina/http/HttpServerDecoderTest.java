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

import java.nio.charset.CharacterCodingException;
import java.nio.charset.Charset;
import java.nio.charset.CharsetEncoder;
import java.util.Queue;

import org.apache.mina.core.buffer.IoBuffer;
import org.apache.mina.core.session.DummySession;
import org.apache.mina.core.session.IoSession;
import org.apache.mina.filter.codec.AbstractProtocolDecoderOutput;
import org.apache.mina.filter.codec.ProtocolDecoder;
import org.apache.mina.http.api.HttpEndOfContent;
import org.apache.mina.http.api.HttpRequest;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

public class HttpServerDecoderTest {
    private static final String DECODER_STATE_ATT = "http.ds";

    private static final CharsetEncoder encoder = Charset.forName("US-ASCII").newEncoder(); //$NON-NLS-1$

    private static final ProtocolDecoder decoder = new HttpServerDecoder();

    /*
     * Use a single session for all requests in order to test state management
     * better
     */
    private static IoSession session = new DummySession();

    /**
     * Build an IO buffer containing a simple minimal HTTP request.
     * 
     * @param method the HTTP method
     * @param body   the option body
     * @return the built IO buffer
     * @throws CharacterCodingException if encoding fails
     */
    protected static IoBuffer getRequestBuffer(String method, String body) throws CharacterCodingException {
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString(method + " / HTTP/1.1\r\nHost: dummy\r\n", encoder);

        if (body != null) {
            buffer.putString("Content-Length: " + body.length() + "\r\n\r\n", encoder);
            buffer.putString(body, encoder);
        } else {
            buffer.putString("\r\n", encoder);
        }

        buffer.rewind();

        return buffer;
    }

    protected static IoBuffer getRequestBuffer(String method) throws CharacterCodingException {
        return getRequestBuffer(method, null);
    }

    protected static class ProtocolDecoderQueue extends AbstractProtocolDecoderOutput {
        public Queue<Object> getQueue() {
            return this.messageQueue;
        }
    }

    /**
     * Execute an HTPP request and return the queue of messages.
     * 
     * @param method the HTTP method
     * @param body   the optional body
     * @return the protocol output and its queue of messages
     * @throws Exception if error occurs (encoding,...)
     */
    protected static ProtocolDecoderQueue executeRequest(String method, String body) throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();

        IoBuffer buffer = getRequestBuffer(method, body); // $NON-NLS-1$

        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }

        return out;
    }
    
    /**
     * Be sure to clean the session to get back in NEW state
     */
    @AfterEach
    public void shutdown() {
        session.removeAttribute(DECODER_STATE_ATT);
    }

    @Test
    public void testGetRequestWithoutBody() throws Exception {
        ProtocolDecoderQueue out = executeRequest("GET", null);
        assertEquals(2, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testGetRequestBody() throws Exception {
        ProtocolDecoderQueue out = executeRequest("GET", "body");
        assertEquals(3, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof IoBuffer);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testPutRequestWithoutBody() throws Exception {
        ProtocolDecoderQueue out = executeRequest("PUT", null);
        assertEquals(2, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testPutRequestBody() throws Exception {
        ProtocolDecoderQueue out = executeRequest("PUT", "body");
        assertEquals(3, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof IoBuffer);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testPostRequestWithoutBody() throws Exception {
        ProtocolDecoderQueue out = executeRequest("POST", null);
        assertEquals(2, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testPostRequestBody() throws Exception {
        ProtocolDecoderQueue out = executeRequest("POST", "body");
        assertEquals(3, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof IoBuffer);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testDeleteRequestWithoutBody() throws Exception {
        ProtocolDecoderQueue out = executeRequest("DELETE", null);
        assertEquals(2, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testDeleteRequestBody() throws Exception {
        ProtocolDecoderQueue out = executeRequest("DELETE", "body");
        assertEquals(3, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof IoBuffer);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testDIRMINA965NoContent() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.1\r\nHost: ", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("dummy\r\n\r\n", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        assertEquals(2, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testDIRMINA965WithContent() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.1\r\nHost: ", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("dummy\r\nContent-Length: 1\r\n\r\nA", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }

        assertEquals(3, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof IoBuffer);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testDIRMINA965WithContentOnTwoChunks() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.1\r\nHost: ", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("dummy\r\nContent-Length: 2\r\n\r\nA", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("B", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        assertEquals(4, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof IoBuffer);
        assertTrue(out.getQueue().poll() instanceof IoBuffer);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void testDIRMINA1035HeadersWithColons() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.0\r\nHost: localhost\r\n", encoder);
        buffer.putString("SomeHeaderA: Value-A\r\n", encoder);
        buffer.putString("SomeHeaderB: Value-B:Has:Some:Colons\r\n", encoder);
        buffer.putString("SomeHeaderC: Value-C\r\n", encoder);
        buffer.putString("SomeHeaderD:\r\n\r\n", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        assertEquals(2, out.getQueue().size());
        HttpRequest request = (HttpRequest) out.getQueue().poll();
        assertEquals("Value-A", request.getHeader("SomeHeaderA".toLowerCase()));
        assertEquals("Value-B:Has:Some:Colons", request.getHeader("SomeHeaderB".toLowerCase()));
        assertEquals("Value-C", request.getHeader("SomeHeaderC".toLowerCase()));
        assertEquals("", request.getHeader("SomeHeaderD".toLowerCase()));
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void verifyThatHeaderWithoutLeadingSpaceIsSupported() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.0\r\nHost:localhost\r\n\r\n", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        assertEquals(2, out.getQueue().size());
        HttpRequest request = (HttpRequest) out.getQueue().poll();
        assertEquals("localhost", request.getHeader("host"));
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void verifyThatLeadingSpacesAreRemovedFromHeader() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.0\r\nHost:  localhost\r\n\r\n", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        assertEquals(2, out.getQueue().size());
        HttpRequest request = (HttpRequest) out.getQueue().poll();
        assertEquals("localhost", request.getHeader("host"));
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }

    @Test
    public void verifyThatTrailingSpacesAreRemovedFromHeader() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.0\r\nHost:localhost  \r\n\r\n", encoder);
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        assertEquals(2, out.getQueue().size());
        HttpRequest request = (HttpRequest) out.getQueue().poll();
        assertEquals("localhost", request.getHeader("host"));
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }
    
    @Test
    public void unterminatedRequestHeadIsRejectedOnceTooLarge() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoSession localSession = new DummySession();
        ProtocolDecoder localDecoder = new HttpServerDecoder(128);

        // A request head that never contains the CRLFCRLF terminator: the
        // decoder must refuse to accumulate it beyond the configured limit
        // instead of growing (and re-parsing) it forever.
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.1\r\nHost: dummy\r\nX-Filler: ", encoder);

        for (int i = 0; i < 8; i++) {
            buffer.putString("aaaaaaaaaaaaaaaa", encoder);
        }

        buffer.rewind();

        try {
            while (buffer.hasRemaining()) {
                localDecoder.decode(localSession, buffer, out);
            }
            
            fail("The over-sized request head should have been rejected");
        } catch (HttpException e) {
            assertEquals(431, e.getStatusCode());
        }

        // The partial-head accumulation state must have been cleaned up
        assertEquals(null, localSession.getAttribute(DECODER_STATE_ATT));
        assertEquals(null, localSession.getAttribute("http.ph"));
    }

    @Test
    public void dosOnRequestWithAdditionalData() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.0\r\nHost:localhost  \r\n\r\ndummy", encoder);
        buffer.rewind();
        int prevBufferPosition = buffer.position();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
            assertNotEquals(prevBufferPosition, buffer.position(), "Buffer at new position");
            prevBufferPosition = buffer.position();
        }
        assertEquals(2, out.getQueue().size());
        HttpRequest request = (HttpRequest) out.getQueue().poll();
        assertEquals("localhost", request.getHeader("host"));
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
        //session.removeAttribute(DECODER_STATE_ATT); // This test leaves session in HEAD state, crashing following test
    }

    @Test
    public void multtiByteContentDoesNotBreakFraming() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("GET / HTTP/1.0\r\nMyHeader: éééééééé\r\nHost: localhost\r\n\r\n", 
                Charset.forName("UTF-8").newEncoder());
        buffer.rewind();
        while (buffer.hasRemaining()) {
            decoder.decode(session, buffer, out);
        }
        assertEquals(2, out.getQueue().size());
        HttpRequest request = (HttpRequest) out.getQueue().poll();
        assertEquals("localhost", request.getHeader("host"));
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
        //session.removeAttribute(DECODER_STATE_ATT); // This test leaves session in HEAD state, crashing following test
    }

    /**
     * Decode the given raw request bytes on a fresh session and expect the
     * framing validation to refuse them before any message is delivered.
     */
    private static void assertRequestRejected(String rawRequest) throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoSession freshSession = new DummySession();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString(rawRequest, encoder);
        buffer.rewind();

        assertThrows(HttpException.class, () -> decoder.decode(freshSession, buffer, out));
        assertEquals(0, out.getQueue().size());
    }

    /**
     * This decoder implements no transfer coding, so accepting a request bearing
     * Transfer-Encoding while ignoring the header would frame the message
     * differently than any intermediary honoring it (request smuggling). It must
     * be refused before the request is delivered downstream.
     */
    @Test
    public void testTransferEncodingIsRejected() throws Exception {
        assertRequestRejected("POST / HTTP/1.1\r\nHost: dummy\r\nTransfer-Encoding: chunked\r\n\r\n"
                + "5\r\nHELLO\r\n0\r\n\r\n");
    }

    @Test
    public void testNegativeContentLengthIsRejected() throws Exception {
        assertRequestRejected("POST / HTTP/1.1\r\nHost: dummy\r\nContent-Length: -1\r\n\r\n");
    }

    @Test
    public void testNonNumericContentLengthIsRejected() throws Exception {
        assertRequestRejected("POST / HTTP/1.1\r\nHost: dummy\r\nContent-Length: +5\r\n\r\nAAAAA");
    }

    /**
     * A Content-Length over Integer.MAX_VALUE used to throw an unchecked
     * NumberFormatException AFTER the request object had already been delivered,
     * desynchronizing the decoder state machine. It must be refused up front.
     */
    @Test
    public void testOversizedContentLengthIsRejected() throws Exception {
        assertRequestRejected("POST / HTTP/1.1\r\nHost: dummy\r\nContent-Length: 99999999999\r\n\r\n");
    }

    /**
     * Duplicate Content-Length headers make the framing ambiguous (a front-end
     * may honor the first while this parser kept the last) : refuse instead of
     * guessing.
     */
    @Test
    public void testDuplicateContentLengthIsRejected() throws Exception {
        assertRequestRejected("POST / HTTP/1.1\r\nHost: dummy\r\nContent-Length: 4\r\nContent-Length: 0\r\n\r\nBODY");
    }

    @Test
    public void testObsoleteLineFoldingIsRejected() throws Exception {
        assertRequestRejected("GET / HTTP/1.1\r\nHost: dummy\r\nX-Folded: a\r\n b\r\n\r\n");
    }

    /**
     * The BODY state used to consume every buffered byte regardless of the
     * declared Content-Length, silently attributing pipelined next-request bytes
     * to the previous request's body. The surplus must be decoded as the next
     * request.
     */
    @Test
    public void testPipelinedRequestAfterBodyIsNotSwallowed() throws Exception {
        ProtocolDecoderQueue out = new ProtocolDecoderQueue();
        IoSession freshSession = new DummySession();
        IoBuffer buffer = IoBuffer.allocate(0).setAutoExpand(true);
        buffer.putString("POST /first HTTP/1.1\r\nHost: dummy\r\nContent-Length: 4\r\n\r\n" + "BODY"
                + "GET /second HTTP/1.1\r\nHost: dummy\r\n\r\n", encoder);
        buffer.rewind();

        while (buffer.hasRemaining()) {
            decoder.decode(freshSession, buffer, out);
        }

        assertEquals(5, out.getQueue().size());
        assertTrue(out.getQueue().poll() instanceof HttpRequest);

        IoBuffer body = (IoBuffer) out.getQueue().poll();
        assertEquals("BODY", body.getString(encoder.charset().newDecoder()));

        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
        assertTrue(out.getQueue().poll() instanceof HttpRequest);
        assertTrue(out.getQueue().poll() instanceof HttpEndOfContent);
    }
}
