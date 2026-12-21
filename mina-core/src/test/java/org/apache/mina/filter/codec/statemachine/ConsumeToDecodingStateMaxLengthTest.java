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
package org.apache.mina.filter.codec.statemachine;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;

import org.apache.mina.core.buffer.IoBuffer;
import org.apache.mina.filter.codec.AbstractProtocolDecoderOutput;
import org.apache.mina.filter.codec.ProtocolDecoderException;
import org.apache.mina.filter.codec.ProtocolDecoderOutput;
import org.junit.jupiter.api.Test;

/**
 * Regression test: the accumulate-until-marker decoding states must enforce a
 * maximum accumulated length, so a peer which never sends the terminator
 * cannot grow the internal auto-expanding buffer without bound (memory
 * exhaustion DoS).
 *
 * @author <a href="http://mina.apache.org">Apache MINA Project</a>
 */
public class ConsumeToDecodingStateMaxLengthTest {

    private final List<Object> products = new ArrayList<>();

    private final ProtocolDecoderOutput out = new AbstractProtocolDecoderOutput() {
        @Override
        public void write(Object message) {
            products.add(message);
        }
    };

    private DecodingState terminatorState(int maxLength) {
        return new ConsumeToTerminatorDecodingState((byte) ';', maxLength) {
            @Override
            protected DecodingState finishDecode(IoBuffer product, ProtocolDecoderOutput out) throws Exception {
                out.write(product);
                return null;
            }
        };
    }

    @Test
    public void testTerminatorStateThrowsWhenLimitExceeded() throws Exception {
        DecodingState state = terminatorState(8);

        // 6 bytes without terminator: accumulated
        assertEquals(state, state.decode(IoBuffer.wrap("aaaaaa".getBytes()), out));

        try {
            // 6 more bytes without terminator: would exceed maxLength = 8
            state.decode(IoBuffer.wrap("aaaaaa".getBytes()), out);
            fail("expected ProtocolDecoderException");
        } catch (ProtocolDecoderException e) {
            // expected
        }
    }

    @Test
    public void testTerminatorStateDecodesWithinLimit() throws Exception {
        DecodingState state = terminatorState(8);

        assertEquals(state, state.decode(IoBuffer.wrap("abc".getBytes()), out));
        state.decode(IoBuffer.wrap("def;".getBytes()), out);

        assertEquals(1, products.size());
        IoBuffer product = (IoBuffer) products.get(0);
        byte[] bytes = new byte[product.remaining()];
        product.get(bytes);
        assertEquals("abcdef", new String(bytes));
    }

    @Test
    public void testCrLfStateThrowsWhenLimitExceeded() throws Exception {
        DecodingState state = new ConsumeToCrLfDecodingState(8) {
            @Override
            protected DecodingState finishDecode(IoBuffer product, ProtocolDecoderOutput out) throws Exception {
                out.write(product);
                return null;
            }
        };

        assertEquals(state, state.decode(IoBuffer.wrap("aaaaaa".getBytes()), out));

        try {
            state.decode(IoBuffer.wrap("aaaaaa".getBytes()), out);
            fail("expected ProtocolDecoderException");
        } catch (ProtocolDecoderException e) {
            // expected
        }
    }

    @Test
    public void testCrLfStateDecodesWithinLimit() throws Exception {
        DecodingState state = new ConsumeToCrLfDecodingState(8) {
            @Override
            protected DecodingState finishDecode(IoBuffer product, ProtocolDecoderOutput out) throws Exception {
                out.write(product);
                return null;
            }
        };

        assertEquals(state, state.decode(IoBuffer.wrap("abc".getBytes()), out));
        state.decode(IoBuffer.wrap("def\r\n".getBytes()), out);

        assertEquals(1, products.size());
        IoBuffer product = (IoBuffer) products.get(0);
        byte[] bytes = new byte[product.remaining()];
        product.get(bytes);
        assertEquals("abcdef", new String(bytes));
    }

    @Test
    public void testDynamicTerminatorStateThrowsWhenLimitExceeded() throws Exception {
        DecodingState state = new ConsumeToDynamicTerminatorDecodingState(8) {
            @Override
            protected boolean isTerminator(byte b) {
                return b == ' ';
            }

            @Override
            protected DecodingState finishDecode(IoBuffer product, ProtocolDecoderOutput out) throws Exception {
                out.write(product);
                return null;
            }
        };

        assertEquals(state, state.decode(IoBuffer.wrap("aaaaaa".getBytes()), out));

        try {
            state.decode(IoBuffer.wrap("aaaaaa".getBytes()), out);
            fail("expected ProtocolDecoderException");
        } catch (ProtocolDecoderException e) {
            // expected
        }
    }

    @Test
    public void testDefaultConstructorStillDecodes() throws Exception {
        DecodingState state = new ConsumeToTerminatorDecodingState((byte) ';') {
            @Override
            protected DecodingState finishDecode(IoBuffer product, ProtocolDecoderOutput out) throws Exception {
                out.write(product);
                return null;
            }
        };

        state.decode(IoBuffer.wrap("hello;".getBytes()), out);
        assertEquals(1, products.size());
    }
}
