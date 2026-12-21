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
package org.apache.mina.filter.codec.statemachine;

import org.apache.mina.core.buffer.IoBuffer;
import org.apache.mina.filter.codec.ProtocolDecoderException;
import org.apache.mina.filter.codec.ProtocolDecoderOutput;

/**
 * {@link DecodingState} which consumes all bytes until a <code>CRLF</code>
 * has been encountered.
 * 
 * @author <a href="http://mina.apache.org">Apache MINA Project</a>
 */
public abstract class ConsumeToCrLfDecodingState implements DecodingState {
    /**
     * The default maximum number of bytes which will be consumed while
     * looking for the <code>CRLF</code> (64 KB). A peer which never sends the
     * <code>CRLF</code> would otherwise grow the internal buffer without
     * bound.
     */
    public static final int DEFAULT_MAX_LENGTH = 65536;

    /**
     * Carriage return character
     */
    private static final byte CR = '\r';

    /**
     * Line feed character
     */
    private static final byte LF = '\n';
    
    private final int maxLength;

    private boolean lastIsCR;

    private IoBuffer buffer;

    /**
     * Creates a new instance using the default maximum length of
     * {@value #DEFAULT_MAX_LENGTH} bytes.
     */
    public ConsumeToCrLfDecodingState() {
        // Do nothing
        this(DEFAULT_MAX_LENGTH);
    }

    /**
     * Creates a new instance using the specified maximum length.
     *
     * @param maxLength the maximum number of bytes which will be consumed
     *        while looking for the <code>CRLF</code>. If this max is reached
     *        a {@link ProtocolDecoderException} will be thrown by
     *        {@link #decode(IoBuffer, ProtocolDecoderOutput)}. Use
     *        {@link Integer#MAX_VALUE} to restore the previous unlimited
     *        behavior.
     */
    public ConsumeToCrLfDecodingState(int maxLength) {
        if (maxLength <= 0) {
            throw new IllegalArgumentException("maxLength: " + maxLength);
        }
        
        this.maxLength = maxLength;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public DecodingState decode(IoBuffer in, ProtocolDecoderOutput out) throws Exception {
        int beginPos = in.position();
        int limit = in.limit();
        int terminatorPos = -1;

        for (int i = beginPos; i < limit; i++) {
            byte b = in.get(i);
            if (b == CR) {
                lastIsCR = true;
            } else {
                if (b == LF && lastIsCR) {
                    terminatorPos = i;
                    break;
                }
                lastIsCR = false;
            }
        }

        int appended = (terminatorPos >= 0) ? Math.max(terminatorPos - 1 - beginPos, 0) : in.remaining();

        if (((buffer == null) ? 0 : buffer.position()) + appended > maxLength) {
            throw new ProtocolDecoderException("Received data exceeds " + maxLength + " byte(s).");
        }

        if (terminatorPos >= 0) {
            IoBuffer product;

            int endPos = terminatorPos - 1;

            if (beginPos < endPos) {
                in.limit(endPos);

                if (buffer == null) {
                    product = in.slice();
                } else {
                    buffer.put(in);
                    product = buffer.flip();
                    buffer = null;
                }

                in.limit(limit);
            } else {
                // When input contained only CR or LF rather than actual data...
                if (buffer == null) {
                    product = IoBuffer.allocate(0);
                } else {
                    int bufferPos = buffer.position();

                    if ((terminatorPos == beginPos) && (bufferPos > 0) && (buffer.get(bufferPos - 1) == CR)) {
                        // The terminating CR arrived in a previous chunk and was accumulated; exclude it from 
                        // the product now that it has been paired with an LF.
                        buffer.position(bufferPos - 1);
                    }

                    product = buffer.flip();
                    buffer = null;
                }
            }
            in.position(terminatorPos + 1);
            return finishDecode(product, out);
        }

        in.position(beginPos);

        if (buffer == null) {
            buffer = IoBuffer.allocate(in.remaining());
            buffer.setAutoExpand(true);
        }

        // Keep any trailing CR in the accumulation buffer: it is only part of
        // the terminator if the *next* chunk starts with an LF, which is
        // handled above when the terminator is found. Rewinding over it here
        // used to drop bare CRs at chunk boundaries, making the decoded
        // product depend on how the input was fragmented.
        buffer.put(in);

        return this;
    }

    /**
     * {@inheritDoc}
     */
    @Override
    public DecodingState finishDecode(ProtocolDecoderOutput out) throws Exception {
        IoBuffer product;
        // When input contained only CR or LF rather than actual data...
        if (buffer == null) {
            product = IoBuffer.allocate(0);
        } else {
            product = buffer.flip();
            buffer = null;
        }
        return finishDecode(product, out);
    }

    /**
     * Invoked when this state has reached a <code>CRLF</code>.
     * 
     * @param product the read bytes including the <code>CRLF</code>.
     * @param out the current {@link ProtocolDecoderOutput} used to write 
     *        decoded messages.
     * @return the next state if a state transition was triggered (use 
     *         <code>this</code> for loop transitions) or <code>null</code> if 
     *         the state machine has reached its end.
     * @throws Exception if the read data violated protocol specification.
     */
    protected abstract DecodingState finishDecode(IoBuffer product, ProtocolDecoderOutput out) throws Exception;
}
