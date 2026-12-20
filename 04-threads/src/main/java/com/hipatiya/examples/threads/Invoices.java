package com.hipatiya.examples.threads;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import java.util.concurrent.CompletableFuture;
import org.springframework.scheduling.annotation.Async;
import org.springframework.transaction.annotation.Transactional;

/** Runs on another thread. */
public class Invoices {

  @PersistenceContext
  private EntityManager em;

  /**
   * Broken: the order belongs to the caller's EntityManager, so this transaction knows nothing about it. The number is
   * saved only if the caller happens to commit later.
   */
  @Async
  @Transactional
  public void issue(Order order) {
    order.setInvoiceNumber("INV-" + order.getId());
  }

  /** Saves the number, but writes the caller's old copy of every other column too. */
  @Async
  @Transactional
  public void issueWithMerge(Order order) {
    order.setInvoiceNumber("INV-" + order.getId());
    em.merge(order);
  }

  /** With a version column the old copy is refused. */
  @Async
  @Transactional
  public void issueWithMerge(VersionedOrder order) {
    order.setInvoiceNumber("INV-" + order.getId());
    em.merge(order);
  }

  /** Takes the id and loads its own copy. */
  @Async
  @Transactional
  public void issue(Long orderId) {
    Order order = em.find(Order.class, orderId);
    order.setInvoiceNumber("INV-" + order.getId());
  }

  @Async
  @Transactional
  public CompletableFuture<Integer> countLines(Order order) {
    return CompletableFuture.completedFuture(order.getLines().size());
  }

  @Async
  @Transactional
  public CompletableFuture<Boolean> exists(Long orderId) {
    return CompletableFuture.completedFuture(em.find(Order.class, orderId) != null);
  }
}
