package com.lan.filetransfer.core;

/** Strict single HTTP byte range, including suffix and open-ended requests. */
public final class ByteRange {
    public final long start, end, length;
    private ByteRange(long start, long end) { this.start = start; this.end = end; this.length = end - start + 1; }
    public static ByteRange parse(String value, long size) throws ApiException {
        if (value == null) return new ByteRange(0, size - 1);
        try {
            if (size <= 0 || !value.startsWith("bytes=") || value.contains(",")) throw new IllegalArgumentException();
            String[] halves = value.substring(6).split("-", -1);
            if (halves.length != 2 || !halves[0].matches("[0-9]*") || !halves[1].matches("[0-9]*")) throw new IllegalArgumentException();
            long start, end;
            if (halves[0].isEmpty()) {
                long suffix = Long.parseLong(halves[1]); if (suffix <= 0) throw new IllegalArgumentException();
                start = suffix >= size ? 0 : size - suffix; end = size - 1;
            } else {
                start = Long.parseLong(halves[0]);
                end = halves[1].isEmpty() ? size - 1 : Math.min(Long.parseLong(halves[1]), size - 1);
            }
            if (start >= size || start > end) throw new IllegalArgumentException();
            return new ByteRange(start, end);
        } catch (IllegalArgumentException ex) { throw new ApiException(416, "INVALID_RANGE", "请求的下载范围无效"); }
    }
}
