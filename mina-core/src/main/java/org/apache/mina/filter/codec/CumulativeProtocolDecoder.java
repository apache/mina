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
package org.apache.mina.filter.codec;

import org.apache.mina.core.buffer.IoBuffer;
import org.apache.mina.core.service.TransportMetadata;
import org.apache.mina.core.session.AttributeKey;
import org.apache.mina.core.session.IoSession;

/**
 * A {@link ProtocolDecoder} that cumulates the content of received buffers to a
 * <em>cumulative buffer</em> to help users implement decoders.
 * <p>
 * If the received {@link IoBuffer} is only a part of a message. decoders should
 * cumulate received buffers to make a message complete or to postpone decoding
 * until more buffers arrive.
 * <p>
 * Here is an example decoder that decodes CRLF terminated lines into
 * <code>Command</code> objects:
 * 
 * <pre>
 * public class CrLfTerminatedCommandLineDecoder extends CumulativeProtocolDecoder {
 * 
 *     private Command parseCommand(IoBuffer in) {
 *         // Convert the bytes in the specified buffer to a
 *         // Command object.
 *         ...
 *     }
 * 
 *     protected boolean doDecode(IoSession session, IoBuffer in, ProtocolDecoderOutput out) throws Exception {
 * 
 *         // Remember the initial position.
 *         int start = in.position();
 * 
 *         // Now find the first CRLF in the buffer.
 *         byte previous = 0;
 *         while (in.hasRemaining()) {
 *             byte current = in.get();
 * 
 *             if (previous == '\r' &amp;&amp; current == '\n') {
 *                 // Remember the current position and limit.
 *                 int position = in.position();
 *                 int limit = in.limit();
 *                 try {
 *                     in.position(start);
 *                     in.limit(position);
 *                     // The bytes between in.position() and in.limit()
 *                     // now contain a full CRLF terminated line.
 *                     out.write(parseCommand(in.slice()));
 *                 } finally {
 *                     // Set the position to point right after the
 *                     // detected line and set the limit to the old
 *                     // one.
 *                     in.position(position);
 *                     in.limit(limit);
 *                 }
 *                 // Decoded one line; CumulativeProtocolDecoder will
 *                 // call me again until I return false. So just
 *                 // return true until there are no more lines in the
 *                 // buffer.
 *                 return true;
 *             }
 * 
 *             previous = current;
 *         }
 * 
 *         // Could not find CRLF in the buffer. Reset the initial
 *         // position to the one we recorded above.
 *         in.position(start);
 * 
 *         return false;
 *     }
 * }
 * </pre>
 * <p>
 * Please note that this decoder simply forward the call to
 * doDecode(IoSession, IoBuffer, ProtocolDecoderOutput) if the
 * underlying transport doesn't have a packet fragmentation. Whether the
 * transport has fragmentation or not is determined by querying
 * {@link TransportMetadata}.
 *
 * @author <a href="http://mina.apache.org">Apache MINA Project</a>
 */
public abstract class CumulativeProtocolDecoder extends ProtocolDecoderAdapter {
    /** The buffer used to store the data in the session */
    private static final AttributeKey BUFFER = new AttributeKey(CumulativeProtocolDecoder.class, "buffer");

    /**
     * The default maximum size in bytes of the cumulative session buffer. A
     * peer sending data that the subclass never manages to decode (doDecode()
     * keeps returning <code>false</code>) would otherwise make the buffer -
     * and the heap - grow without limit on a single connection. The 16 MB
     * default is far above any of the shipped decoders' message sizes; it can
     * be changed globally with the
     * <code>org.apache.mina.codec.maxCumulativeSize</code> system property, or per
     * decoder with {@link #setMaxCumulativeSize(int)}. A value of <code>0</code>
     * or less disables the limit (previous, unbounded behavior).
     */
    public static final int DEFAULT_MAX_CUMULATIVE_SIZE = Integer.getInteger(
            "org.apache.mina.codec.maxCumulativeSize", 16 * 1024 * 1024);

    /** The maximum size in bytes of the cumulative session buffer */
    private int maxCumulativeSize = DEFAULT_MAX_CUMULATIVE_SIZE;

    /** 
     * A flag set to true if we handle fragmentation accordingly to the TransportMetadata setting. 
     * It can be set to false if needed (UDP with fragments, for instance). the default value is 'true'
     */
    private boolean transportMetadataFragmentation = true;

    /**
     * Creates a new instance.
     */
    protected CumulativeProtocolDecoder() {
        // Do nothing
    }

    /**
     * Cumulates content of <code>in</code> into internal buffer and forwards
     * decoding request to
     * doDecode(IoSession, IoBuffer, ProtocolDecoderOutput).
     * <code>doDecode()</code> is invoked repeatedly until it returns <code>false</code>
     * and the cumulative buffer is compacted after decoding ends.
     *
     * @throws IllegalStateException
     *             if your <code>doDecode()</code> returned <code>true</code> not
     *             consuming the cumulative buffer.
     */
    @Override
    public void decode(IoSession session, IoBuffer in, ProtocolDecoderOutput out) throws Exception {
        if (transportMetadataFragmentation && !session.getTransportMetadata().hasFragmentation()) {
            while (in.hasRemaining()) {
                if (!doDecode(session, in, out)) {
                    break;
                }
            }

            return;
        }

        boolean usingSessionBuffer = true;
        IoBuffer buf = (IoBuffer) session.getAttribute(BUFFER);
        // If we have a session buffer, append data to that; otherwise
        // use the buffer read from the network directly.
        if (buf != null) {
            // Refuse to cumulate more than maxCumulativeSize bytes: a peer
            // sending data the subclass never manages to decode must fail the
            // session instead of growing the heap without limit.
            if (maxCumulativeSize > 0) {
                long cumulated = buf.position() + (long) in.remaining();

                if (cumulated > maxCumulativeSize) {
                    removeSessionBuffer(session);
                    
                    throw new ProtocolDecoderException("The cumulative session buffer grew to " + cumulated
                            + " bytes, exceeding the " + maxCumulativeSize
                            + " bytes limit (see CumulativeProtocolDecoder.setMaxCumulativeSize())");
                }
            }

            // Make sure that the buffer is auto-expanded.
            if (buf.isAutoExpand()) {
                try {
                    buf.put(in);
                    buf.flip();
                } catch (IllegalStateException | IndexOutOfBoundsException e) {
                    // A user called derivation method (e.g. slice()),
                    // which disables auto-expansion of the parent buffer.
                }
            } else {
                // Reallocate the buffer if append operation failed due to
                // derivation or disabled auto-expansion.
                buf.flip();
                IoBuffer newBuf = IoBuffer.allocate(buf.remaining() + in.remaining()).setAutoExpand(true);
                newBuf.order(buf.order());
                newBuf.put(buf);
                newBuf.put(in);
                newBuf.flip();
                buf.free();
                buf = newBuf;
    
                // Update the session attribute.
                session.setAttribute(BUFFER, buf);
            }
        } else {
            buf = in;
            usingSessionBuffer = false;
        }

        try { 
            for (;;) {
                int oldPos = buf.position();
                boolean decoded = doDecode(session, buf, out);
                if (decoded) {
                    if (buf.position() == oldPos) {
                        throw new IllegalStateException("doDecode() can't return true when buffer is not consumed.");
                    }
    
                    if (!buf.hasRemaining()) {
                        break;
                    }
                } else {
                    break;
                }
            }
        } catch (Exception | Error e) {
            // doDecode() threw: the cumulative buffer is still flipped in
            // read mode, with the messages decoded (and delivered) by the
            // earlier iterations before its position. If we left it stored
            // in the session, the next decode() call would append new data
            // at the current position and flip the buffer again, re-reading
            // - and re-delivering to the handler - those already-consumed
            // messages. A decoding error may cost the accumulated remainder,
            // but it must never replay consumed input, so discard the buffer
            // before propagating the exception.
            if (usingSessionBuffer) {
                removeSessionBuffer(session);
            }

            throw e;
        }

        // if there is any data left that cannot be decoded, we store
        // it in a buffer in the session and next time this decoder is
        // invoked the session buffer gets appended to
        if (buf.hasRemaining()) {
            if (usingSessionBuffer && buf.isAutoExpand()) {
                buf.compact();
            } else {
                storeRemainingInSession(buf, session);
            }
        } else {
            if (usingSessionBuffer) {
                removeSessionBuffer(session);
            }
        }
    }

    /**
     * Implement this method to consume the specified cumulative buffer and
     * decode its content into message(s).
     *
     * @param session The current Session
     * @param in the cumulative buffer
     * @param out The {@link ProtocolDecoderOutput} that will receive the decoded message
     * @return <code>true</code> if and only if there's more to decode in the buffer
     *         and you want to have <code>doDecode</code> method invoked again.
     *         Return <code>false</code> if remaining data is not enough to decode,
     *         then this method will be invoked again when more data is
     *         cumulated.
     * @throws Exception if cannot decode <code>in</code>.
     */
    protected abstract boolean doDecode(IoSession session, IoBuffer in, ProtocolDecoderOutput out) throws Exception;

    /**
     * Releases the cumulative buffer used by the specified <code>session</code>.
     * Please don't forget to call <code>super.dispose( session )</code> when you
     * override this method.
     */
    @Override
    public void dispose(IoSession session) throws Exception {
        removeSessionBuffer(session);
    }

    private void removeSessionBuffer(IoSession session) {
        IoBuffer buf = (IoBuffer) session.removeAttribute(BUFFER);
        
        if (buf != null) {
            buf.free();
        }
    }

    private void storeRemainingInSession(IoBuffer buf, IoSession session) {
        final IoBuffer remainingBuf = IoBuffer.allocate(buf.capacity()).setAutoExpand(true);

        remainingBuf.order(buf.order());
        remainingBuf.put(buf);

        removeSessionBuffer(session);
        
        session.setAttribute(BUFFER, remainingBuf);
    }
    
    /**
     * Let the user change the way we handle fragmentation. If set to <code>false</code>, the 
     * decode() method will not check the TransportMetadata fragmentation capability
     *  
     * @param transportMetadataFragmentation The flag to set.
     */
    public void setTransportMetadataFragmentation(boolean transportMetadataFragmentation) {
        this.transportMetadataFragmentation = transportMetadataFragmentation;
    }

    /**
     * @return the maximum size in bytes the cumulative session buffer may
     * grow to before the decoder fails the session with a
     * {@link ProtocolDecoderException}. A value of <code>0</code> or less means
     * no limit.
     */
    public int getMaxCumulativeSize() {
        return maxCumulativeSize;
    }

    /**
     * Sets the maximum size in bytes the cumulative session buffer may grow
     * to before the decoder fails the session with a
     * {@link ProtocolDecoderException}, protecting the heap against a peer
     * that sends data the subclass never manages to decode. Defaults to
     * {@link #DEFAULT_MAX_CUMULATIVE_SIZE}.
     *
     * @param maxCumulativeSize the limit; a value of <code>0</code> or less
     * disables it (unbounded cumulation)
     */
    public void setMaxCumulativeSize(int maxCumulativeSize) {
        this.maxCumulativeSize = maxCumulativeSize;
    }
}
