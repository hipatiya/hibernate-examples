package com.hipatiya.examples.orders;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.sql.Connection;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.concurrent.atomic.AtomicInteger;
import javax.sql.DataSource;

/** Wraps a DataSource and counts the rows Hibernate reads through it. */
final class RowCounter {

  final AtomicInteger rows = new AtomicInteger();

  DataSource wrap(DataSource dataSource) {
    return proxy(DataSource.class, dataSource);
  }

  private <T> T proxy(Class<T> type, Object target) {
    return type.cast(
        Proxy.newProxyInstance(
            type.getClassLoader(),
            new Class<?>[] {type},
            (self, method, args) -> {
              Object result;
              try {
                result = method.invoke(target, args);
              } catch (InvocationTargetException e) {
                throw e.getCause();
              }
              if (target instanceof ResultSet && method.getName().equals("next") && (boolean) result) {
                rows.incrementAndGet();
              }
              return result != null && leadsToRows(method.getReturnType()) ? proxy(method.getReturnType(), result) : result;
            }));
  }

  private static boolean leadsToRows(Class<?> type) {
    return type == Connection.class || type == ResultSet.class || Statement.class.isAssignableFrom(type);
  }
}
