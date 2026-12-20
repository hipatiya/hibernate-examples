package com.hipatiya.examples.crud;

import java.io.FilterInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.Socket;
import java.util.concurrent.atomic.AtomicLong;
import javax.net.SocketFactory;

/**
 * Gives the PostgreSQL driver a socket that counts the bytes the database sends. Public, with a public constructor,
 * because the driver creates it by name.
 */
public class CountingSocketFactory extends SocketFactory {

  static final AtomicLong BYTES_READ = new AtomicLong();

  @Override
  public Socket createSocket() {
    return new Socket() {
      @Override
      public InputStream getInputStream() throws IOException {
        return new FilterInputStream(super.getInputStream()) {
          @Override
          public int read(byte[] bytes, int offset, int length) throws IOException {
            int count = in.read(bytes, offset, length);
            BYTES_READ.addAndGet(Math.max(count, 0));
            return count;
          }

          @Override
          public int read() throws IOException {
            int value = in.read();
            BYTES_READ.addAndGet(value < 0 ? 0 : 1);
            return value;
          }
        };
      }
    };
  }

  @Override
  public Socket createSocket(String host, int port) {
    throw new UnsupportedOperationException();
  }

  @Override
  public Socket createSocket(String host, int port, InetAddress localHost, int localPort) {
    throw new UnsupportedOperationException();
  }

  @Override
  public Socket createSocket(InetAddress host, int port) {
    throw new UnsupportedOperationException();
  }

  @Override
  public Socket createSocket(InetAddress address, int port, InetAddress localAddress, int localPort) {
    throw new UnsupportedOperationException();
  }
}
