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

import java.nio.ByteBuffer;
import java.util.HashMap;
import java.util.Map;
import java.util.regex.Pattern;

import org.apache.mina.core.buffer.IoBuffer;
import org.apache.mina.core.session.IoSession;
import org.apache.mina.filter.codec.ProtocolDecoder;
import org.apache.mina.filter.codec.ProtocolDecoderOutput;
import org.apache.mina.http.api.HttpEndOfContent;
import org.apache.mina.http.api.HttpMethod;
import org.apache.mina.http.api.HttpStatus;
import org.apache.mina.http.api.HttpVersion;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The HTTP decoder
 * 
 * @author <a href="http://mina.apache.org">Apache MINA Project</a>
 */
public class HttpServerDecoder implements ProtocolDecoder {
    private static final Logger LOGGER = LoggerFactory.getLogger(HttpServerCodec.class);

    /**
     * The default maximum size in bytes of an accumulated HTTP request head
     * (request line plus headers). A peer that keeps sending header bytes
     * without ever terminating the head (CRLFCRLF) would otherwise make the
     * decoder accumulate and re-parse an ever-growing buffer, exhausting the
     * heap with a single unauthenticated connection. The 16 KB default is in
     * line with mainstream HTTP servers; it can be changed globally with the
     * <code>org.apache.mina.http.maxRequestHeadSize</code> system property, or
     * per decoder with the {@link #HttpServerDecoder(int)} constructor.
     * A value of <code>0</code> or less disables the limit (previous, unbounded
     * behavior).
     */
    public static final int DEFAULT_MAX_REQUEST_HEAD_SIZE = Integer.getInteger(
            "org.apache.mina.http.maxRequestHeadSize", 16 * 1024);

    /** The maximum size in bytes of an accumulated HTTP request head */
    private final int maxRequestHeadSize;
    
    /** Key for decoder current state */
    private static final String DECODER_STATE_ATT = "http.ds";

    /** Key for the partial HTTP requests head */
    private static final String PARTIAL_HEAD_ATT = "http.ph";

    /** Key for the number of bytes remaining to read for completing the body */
    private static final String BODY_REMAINING_BYTES = "http.brb";
    
    /** Regex to parse raw headers and body */
    public static final byte[] RAW_VALUE_BYTES = { 0x0d, 0x0a, 0x0d, 0x0a };

    /** Regex to parse HttpRequest Request Line */
    public static final Pattern REQUEST_LINE_PATTERN = Pattern.compile(" ");

    /** Regex to parse out QueryString from HttpRequest */
    public static final Pattern QUERY_STRING_PATTERN = Pattern.compile("\\?");

    /** Regex to parse out parameters from query string */
    public static final Pattern PARAM_STRING_PATTERN = Pattern.compile("\\&|;");

    /** Regex to parse out key/value pairs */
    public static final Pattern KEY_VALUE_PATTERN = Pattern.compile("=");

    /** Regex to parse raw headers and body */
    public static final Pattern RAW_VALUE_PATTERN = Pattern.compile("\\r\\n\\r\\n");

    /** Regex to parse raw headers from body */
    public static final Pattern HEADERS_BODY_PATTERN = Pattern.compile("\\r\\n");

    /** Regex to parse header name and value */
    public static final Pattern HEADER_VALUE_PATTERN = Pattern.compile(":");

    /** Regex to split cookie header following RFC6265 Section 5.4 */
    public static final Pattern COOKIE_SEPARATOR_PATTERN = Pattern.compile(";");

    /** A Content-Length value is a plain sequence of ASCII digits (RFC 9110 8.6) */
    private static final Pattern CONTENT_LENGTH_VALUE_PATTERN = Pattern.compile("[0-9]+");
    /**
     * Creates a new HttpServerDecoder instance, limiting the accumulated HTTP
     * request head to {@link #DEFAULT_MAX_REQUEST_HEAD_SIZE} bytes.
     */
    public HttpServerDecoder() {
        this(DEFAULT_MAX_REQUEST_HEAD_SIZE);
    }

    /**
     * Creates a new HttpServerDecoder instance
     *
     * @param maxRequestHeadSize the maximum size in bytes of an accumulated
     * HTTP request head (request line plus headers); requests whose head
     * exceeds this size fail with an {@link HttpException} (431). A value of
     * <code>0</code> or less disables the limit.
     */
    public HttpServerDecoder(int maxRequestHeadSize) {
        this.maxRequestHeadSize = maxRequestHeadSize;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void decode(IoSession session, IoBuffer msg, ProtocolDecoderOutput out) {
        DecoderState state = (DecoderState) session.getAttribute(DECODER_STATE_ATT);
        
        if (null == state) {
            state = DecoderState.NEW;
            session.setAttribute(DECODER_STATE_ATT, state);
        }
        
        switch (state) {
            case HEAD:
                if (LOGGER.isDebugEnabled()) {
                    LOGGER.debug("decoding HEAD");
                }
                
                // grab the stored a partial HEAD request
                ByteBuffer oldBuffer = (ByteBuffer) session.getAttribute(PARTIAL_HEAD_ATT);
                // concat the old buffer and the new incoming one
                // now let's decode like it was a new message
                msg = IoBuffer.allocate(oldBuffer.remaining() + msg.remaining()).put(oldBuffer).put(msg).flip();
                
            case NEW:
                if (LOGGER.isDebugEnabled()) {
                    LOGGER.debug("decoding NEW");
                }
                
                HttpRequestImpl httpRequest = parseHttpRequestHead(msg.buf());
                session.removeAttribute(DECODER_STATE_ATT);

                if (httpRequest == null) {
                    // Refuse to accumulate more than maxRequestHeadSize bytes for a
                    // single request head: a peer withholding the CRLFCRLF terminator
                    // must not be able to grow the partial-head buffer (and the
                    // re-parse work on every read) without bound.
                    if ((maxRequestHeadSize > 0) && (msg.remaining() > maxRequestHeadSize)) {
                        session.removeAttribute(PARTIAL_HEAD_ATT);
                        session.removeAttribute(DECODER_STATE_ATT);
                        
                        throw new HttpException(HttpStatus.CLIENT_ERROR_REQUEST_HEADER_FIELDS_TOO_LARGE,
                                "HTTP request head exceeds " + maxRequestHeadSize + " bytes");
                    }
        
                    // we copy the incoming BB because it's going to be recycled by the inner IoProcessor for next reads
                    ByteBuffer partial = ByteBuffer.allocate(msg.remaining());
                    partial.put(msg.buf());
                    partial.flip();
                    // no request decoded, we accumulate
                    session.setAttribute(PARTIAL_HEAD_ATT, partial);
                    session.setAttribute(DECODER_STATE_ATT, DecoderState.HEAD);
                    break;
                } else {
                    // RFC 9112 : the message framing headers must be validated
                    // BEFORE the request object is delivered downstream, otherwise a
                    // late framing error leaves the decoder desynchronized from the
                    // handler.
                    if (httpRequest.getHeader("transfer-encoding") != null) {
                        // This decoder implements no transfer coding: accepting the
                        // request while ignoring the header would make this parser
                        // frame the message differently than any intermediary that
                        // honors it (request smuggling), so refuse it.
                        throw new HttpException(HttpStatus.CLIENT_ERROR_BAD_REQUEST,
                                "Transfer-Encoding is not supported");
                    }

                    // is it a request with some body content ?
                    String contentLen = httpRequest.getHeader("content-length");

                    int bodyLength = contentLen != null ? parseContentLength(contentLen) : -1;

                    out.write(httpRequest);

                    if (contentLen != null) {
                        if (LOGGER.isDebugEnabled()) {
                            LOGGER.debug("found content len : {}", contentLen);
                        }

                        session.setAttribute(BODY_REMAINING_BYTES, Integer.valueOf(bodyLength));
                        session.setAttribute(DECODER_STATE_ATT, DecoderState.BODY);
                        // fallthrough, process body immediately
                    } else {
                        if (LOGGER.isDebugEnabled()) {
                            LOGGER.debug("request without content");
                        }
                        
                        session.setAttribute(DECODER_STATE_ATT, DecoderState.NEW);
                        out.write(new HttpEndOfContent());

                        if (msg.hasRemaining()) {
                            // surplus bytes belong to the next pipelined request : decode
                            // them now, as msg may be a reassembled copy (HEAD state) that
                            // the caller never sees again
                            decode(session, msg, out);
                        }

                        break;
                    }
                }
    
            case BODY:
                int bodyRemaining = (Integer) session.getAttribute(BODY_REMAINING_BYTES);
                // consume at most the declared body size : any surplus bytes belong
                // to the next pipelined request and must be left in the buffer
                int chunkSize = Math.min(msg.remaining(), bodyRemaining);

                if (LOGGER.isDebugEnabled()) {
                    LOGGER.debug("decoding BODY: {} bytes", chunkSize);
                }

                // send the chunk of body
                if (chunkSize != 0) {
                    IoBuffer wb = IoBuffer.allocate(chunkSize);
                    int oldLimit = msg.limit();
                    msg.limit(msg.position() + chunkSize);
                    wb.put(msg);
                    msg.limit(oldLimit);
                    wb.flip();
                    out.write(wb);
                }

                int remaining = bodyRemaining - chunkSize;
    
                if (remaining <= 0) {
                    if (LOGGER.isDebugEnabled()) {
                        LOGGER.debug("end of HTTP body");
                    }

                    session.setAttribute(DECODER_STATE_ATT, DecoderState.NEW);
                    session.removeAttribute(BODY_REMAINING_BYTES);
                    out.write(new HttpEndOfContent());

                    if (msg.hasRemaining()) {
                        // surplus bytes belong to the next pipelined request : decode
                        // them now, as msg may be a reassembled copy (HEAD state) that
                        // the caller never sees again
                        decode(session, msg, out);
                    }
                } else {
                    session.setAttribute(BODY_REMAINING_BYTES, Integer.valueOf(remaining));
                }
    
                break;
    
            default:
                throw new HttpException(HttpStatus.CLIENT_ERROR_BAD_REQUEST, "Unknonwn decoder state : " + state);
        }
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void finishDecode(IoSession session, ProtocolDecoderOutput out) throws Exception {
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public void dispose(IoSession session) throws Exception {
    }

    /**
     * Parses a Content-Length header value strictly (RFC 9110 8.6) : plain
     * ASCII digits only, no sign, and it must fit in an int. Anything else is
     * rejected with a 400 before the request framing is trusted.
     *
     * @param contentLen the raw header value
     * @return the parsed length
     * @throws HttpException if the value is not a valid content length
     */
    private static int parseContentLength(String contentLen) {
        String value = contentLen.trim();

        if (!CONTENT_LENGTH_VALUE_PATTERN.matcher(value).matches()) {
            throw new HttpException(HttpStatus.CLIENT_ERROR_BAD_REQUEST, "Invalid Content-Length value");
        }

        long length;

        try {
            length = Long.parseLong(value);
        } catch (NumberFormatException e) {
            throw new HttpException(HttpStatus.CLIENT_ERROR_BAD_REQUEST, "Invalid Content-Length value");
        }

        if (length > Integer.MAX_VALUE) {
            throw new HttpException(HttpStatus.CLIENT_ERROR_BAD_REQUEST, "Content-Length too large");
        }

        return (int) length;
    }
    
    private HttpRequestImpl parseHttpRequestHead(ByteBuffer buffer) {
        int foundEndHeaders = ArrayIndexOf(buffer.array(), RAW_VALUE_BYTES, buffer.position(), buffer.limit());
    
        if (foundEndHeaders < 0) {
            // we didn't receive the full HTTP head
            return null;
        }

        String headers = new String(buffer.array(), buffer.position(), foundEndHeaders-buffer.position());
        
        String[] headerFields = HEADERS_BODY_PATTERN.split(headers);

        String requestLine = headerFields[0];
        Map<String, String> generalHeaders = new HashMap<>();

        for (String header : headerFields) {
            if (!header.isEmpty() && (header.charAt(0) == ' ' || header.charAt(0) == '\t')) {
                // obsolete line folding (RFC 9112 5.2) : rejecting is allowed and
                // safer than misparsing the continuation as a garbage header name
                throw new HttpException(HttpStatus.CLIENT_ERROR_BAD_REQUEST,
                        "Obsolete header line folding is not supported");
            }

            int firstColon = header.indexOf(':');
            if (firstColon > 0) {
                String name = header.substring(0, firstColon).toLowerCase();

                if ("content-length".equals(name) && generalHeaders.containsKey(name)) {
                    // Duplicate Content-Length headers make the framing ambiguous
                    // (front-ends may honor the first one while the HashMap keeps
                    // the last) : reject instead of guessing (RFC 9112 6.2)
                    throw new HttpException(HttpStatus.CLIENT_ERROR_BAD_REQUEST,
                            "Multiple Content-Length headers");
                }

                generalHeaders.put(name, header.substring(firstColon + 1).trim());
            } else {
                generalHeaders.put(header.trim(), "");
            }
        }

        String[] elements = REQUEST_LINE_PATTERN.split(requestLine);
        HttpMethod method = HttpMethod.valueOf(elements[0]);
        HttpVersion version = HttpVersion.fromString(elements[2]);
        String[] pathFrags = QUERY_STRING_PATTERN.split(elements[1]);
        String requestedPath = pathFrags[0];
        String queryString = pathFrags.length == 2 ? pathFrags[1] : "";

        // we put the buffer position where we found the beginning of the HTTP body
        buffer.position(foundEndHeaders + 4);

        return new HttpRequestImpl(version, method, requestedPath, queryString, generalHeaders);
    }

    /**
     * Find the index of a byte sequence instead a larger byte sequence
     */
    private static int ArrayIndexOf(byte[] haystack, byte[] needle, int startIndex, int limit) {
        if (needle.length == 0) {
            return 0;
        }

        for (int i = startIndex; i <= limit - needle.length; i++) {
            boolean match = true;

            for (int j = 0; j < needle.length; j++) {
                if (haystack[i + j] != needle[j]) {
                    match = false;
                    break;
                }
            }

            if (match) {
                return i;
            }
        }

        return -1;
    }
}
