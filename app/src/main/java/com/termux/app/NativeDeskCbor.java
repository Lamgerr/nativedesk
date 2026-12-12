package com.termux.app;

import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * Minimal CBOR codec for the CTAP2 passkey socket protocol: major types
 * 0-5 (unsigned/negative ints, byte/text strings, arrays, maps) plus the
 * simple values false/true/null and half/single/double floats on decode.
 * Integers decode to {@link Long}, maps to {@link LinkedHashMap} with
 * Long/String/byte[] keys preserved in wire order.
 */
final class NativeDeskCbor {
    private NativeDeskCbor() {
    }

    static final class Cursor {
        int pos;

        Cursor(int pos) {
            this.pos = pos;
        }
    }

    static Object decode(byte[] data, Cursor cursor) {
        if (cursor.pos >= data.length)
            throw new IllegalArgumentException("Unexpected end of CBOR data");
        int initial = data[cursor.pos++] & 0xff;
        int major = initial >> 5;
        int info = initial & 0x1f;
        switch (major) {
            case 0:
                return readArgument(data, cursor, info);
            case 1:
                return -1L - readArgument(data, cursor, info);
            case 2: {
                long length = readArgument(data, cursor, info);
                if (length < 0 || cursor.pos + length > data.length)
                    throw new IllegalArgumentException("Truncated CBOR byte string");
                byte[] value = new byte[(int) length];
                System.arraycopy(data, cursor.pos, value, 0, (int) length);
                cursor.pos += (int) length;
                return value;
            }
            case 3: {
                long length = readArgument(data, cursor, info);
                if (length < 0 || cursor.pos + length > data.length)
                    throw new IllegalArgumentException("Truncated CBOR text string");
                String value = new String(data, cursor.pos, (int) length, StandardCharsets.UTF_8);
                cursor.pos += (int) length;
                return value;
            }
            case 4: {
                long length = readArgument(data, cursor, info);
                List<Object> list = new ArrayList<>();
                if (length == -1) {
                    while (!isBreak(data, cursor))
                        list.add(decode(data, cursor));
                } else {
                    for (long i = 0; i < length; i++)
                        list.add(decode(data, cursor));
                }
                return list;
            }
            case 5: {
                long length = readArgument(data, cursor, info);
                Map<Object, Object> map = new LinkedHashMap<>();
                if (length == -1) {
                    while (!isBreak(data, cursor)) {
                        Object key = decode(data, cursor);
                        map.put(key, decode(data, cursor));
                    }
                } else {
                    for (long i = 0; i < length; i++) {
                        Object key = decode(data, cursor);
                        map.put(key, decode(data, cursor));
                    }
                }
                return map;
            }
            case 7: {
                if (info == 20) return Boolean.FALSE;
                if (info == 21) return Boolean.TRUE;
                if (info == 22) return null;
                if (info == 25) {
                    int bits = ((data[cursor.pos] & 0xff) << 8) | (data[cursor.pos + 1] & 0xff);
                    cursor.pos += 2;
                    return halfToDouble(bits);
                }
                if (info == 26) {
                    int bits = (data[cursor.pos] & 0xff) << 24 | (data[cursor.pos + 1] & 0xff) << 16 |
                        (data[cursor.pos + 2] & 0xff) << 8 | (data[cursor.pos + 3] & 0xff);
                    cursor.pos += 4;
                    return (double) Float.intBitsToFloat(bits);
                }
                if (info == 27) {
                    long bits = 0;
                    for (int i = 0; i < 8; i++)
                        bits = (bits << 8) | (data[cursor.pos + i] & 0xffL);
                    cursor.pos += 8;
                    return Double.longBitsToDouble(bits);
                }
                throw new IllegalArgumentException("Unsupported CBOR simple value " + info);
            }
            default:
                throw new IllegalArgumentException("Unsupported CBOR major type " + major);
        }
    }

    private static boolean isBreak(byte[] data, Cursor cursor) {
        if (cursor.pos < data.length && (data[cursor.pos] & 0xff) == 0xff) {
            cursor.pos++;
            return true;
        }
        return false;
    }

    private static long readArgument(byte[] data, Cursor cursor, int info) {
        if (info < 24)
            return info;
        if (info == 24)
            return data[cursor.pos++] & 0xffL;
        if (info == 25) {
            long value = ((data[cursor.pos] & 0xffL) << 8) | (data[cursor.pos + 1] & 0xffL);
            cursor.pos += 2;
            return value;
        }
        if (info == 26) {
            long value = 0;
            for (int i = 0; i < 4; i++)
                value = (value << 8) | (data[cursor.pos + i] & 0xffL);
            cursor.pos += 4;
            return value;
        }
        if (info == 27) {
            long value = 0;
            for (int i = 0; i < 8; i++)
                value = (value << 8) | (data[cursor.pos + i] & 0xffL);
            cursor.pos += 8;
            return value;
        }
        if (info == 31)
            return -1; // indefinite length
        throw new IllegalArgumentException("Unsupported CBOR additional info " + info);
    }

    private static double halfToDouble(int bits) {
        int sign = (bits >> 15) & 1;
        int exponent = (bits >> 10) & 0x1f;
        int fraction = bits & 0x3ff;
        double value;
        if (exponent == 0)
            value = fraction * Math.pow(2, -24);
        else if (exponent == 31)
            value = fraction == 0 ? Double.POSITIVE_INFINITY : Double.NaN;
        else
            value = (1 + fraction / 1024.0) * Math.pow(2, exponent - 15);
        return sign == 1 ? -value : value;
    }

    static byte[] encode(Object value) {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        encodeInto(out, value);
        return out.toByteArray();
    }

    private static void encodeInto(ByteArrayOutputStream out, Object value) {
        if (value == null) {
            out.write(0xf6);
        } else if (value instanceof Boolean) {
            out.write((Boolean) value ? 0xf5 : 0xf4);
        } else if (value instanceof Number) {
            long number = ((Number) value).longValue();
            if (number >= 0)
                writeHead(out, 0, number);
            else
                writeHead(out, 1, -1 - number);
        } else if (value instanceof byte[]) {
            byte[] bytes = (byte[]) value;
            writeHead(out, 2, bytes.length);
            out.write(bytes, 0, bytes.length);
        } else if (value instanceof String) {
            byte[] bytes = ((String) value).getBytes(StandardCharsets.UTF_8);
            writeHead(out, 3, bytes.length);
            out.write(bytes, 0, bytes.length);
        } else if (value instanceof List) {
            List<?> list = (List<?>) value;
            writeHead(out, 4, list.size());
            for (Object item : list)
                encodeInto(out, item);
        } else if (value instanceof Map) {
            Map<?, ?> map = (Map<?, ?>) value;
            writeHead(out, 5, map.size());
            for (Map.Entry<?, ?> entry : map.entrySet()) {
                encodeInto(out, entry.getKey());
                encodeInto(out, entry.getValue());
            }
        } else {
            throw new IllegalArgumentException("Cannot CBOR-encode " + value.getClass());
        }
    }

    private static void writeHead(ByteArrayOutputStream out, int major, long argument) {
        int head = major << 5;
        if (argument < 24) {
            out.write(head | (int) argument);
        } else if (argument <= 0xff) {
            out.write(head | 24);
            out.write((int) argument);
        } else if (argument <= 0xffff) {
            out.write(head | 25);
            out.write((int) (argument >> 8));
            out.write((int) argument);
        } else if (argument <= 0xffffffffL) {
            out.write(head | 26);
            for (int shift = 24; shift >= 0; shift -= 8)
                out.write((int) (argument >> shift));
        } else {
            out.write(head | 27);
            for (int shift = 56; shift >= 0; shift -= 8)
                out.write((int) (argument >> shift));
        }
    }
}
