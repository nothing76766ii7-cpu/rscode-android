package dev.rscode.mobile;

import java.io.*;
import java.nio.*;
import java.nio.charset.*;
import java.util.Arrays;

final class Document {
  static final int LIMIT = 1024 * 1024;
  static final Charset UTF8 = StandardCharsets.UTF_8;
  final boolean bom;
  final String eol, text;

  Document(String text, boolean bom, String eol) {
    this.text = text;
    this.bom = bom;
    this.eol = eol;
  }

  static Document read(InputStream input) throws IOException {
    if (input == null) throw new IOException("Provider returned no stream");
    ByteArrayOutputStream out = new ByteArrayOutputStream();
    byte[] block = new byte[8192];
    for (int n; (n = input.read(block)) != -1; ) {
      if (out.size() + n > LIMIT) throw new IOException("File exceeds 1 MiB");
      out.write(block, 0, n);
    }
    String s = UTF8.newDecoder().decode(ByteBuffer.wrap(out.toByteArray())).toString();
    if (s.indexOf('\0') >= 0) throw new IOException("Binary file");
    boolean bom = s.startsWith("\ufeff");
    if (bom) s = s.substring(1);
    String eol = s.contains("\r\n") ? "\r\n" : s.contains("\r") ? "\r" : "\n";
    String normalized = s.replace(eol, "\n");
    if (normalized.contains("\r") || !normalized.replace("\n", eol).equals(s))
      throw new IOException("Mixed line endings: refusing to normalize");
    return new Document(normalized, bom, eol);
  }

  byte[] encode(String value) throws IOException {
    String s = (bom ? "\ufeff" : "") + value.replace("\n", eol);
    ByteBuffer data = UTF8.newEncoder().encode(CharBuffer.wrap(s));
    if (data.remaining() > LIMIT) throw new IOException("Save exceeds 1 MiB");
    return Arrays.copyOfRange(
        data.array(), data.arrayOffset() + data.position(), data.arrayOffset() + data.limit());
  }
}
