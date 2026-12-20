# Hibernate examples

Small, runnable projects behind the Hibernate posts on the [Hipatiya blog](https://www.hipatiya.com/en/blog).
Each module shows one problem, the code that causes it and the code that avoids it, as tests you can run.

You need Java 21 or later (only `04-threads` needs it, for virtual threads; the rest is compiled for 17). The tests
start their own PostgreSQL 18 (an embedded binary), so there is no database or Docker to set up. The first run downloads
the dependencies.

```bash
./mvnw test                    # Hibernate 7.4
./mvnw test -Phibernate-6.6
./mvnw test -Phibernate-5.6
```

## Modules

### 01-first-level-cache-payment

An account holds 100. Our payment reads it, another payment withdraws 80, then we lock the row and withdraw 50.

| How the lock is taken | Balance in the object | Result |
| --- | --- | --- |
| After the account was read (`find`, `lock` or a query) | 100 | Approved; the withdrawal of 80 is lost |
| On the first read (`find` with `PESSIMISTIC_WRITE`) | 20 | Rejected |
| Later, with `refresh` and `PESSIMISTIC_WRITE` | 20 | Rejected |
| No lock, entity has `@Version` | 100 | `OptimisticLockException` |
| `balance = balance - 50`, no condition | 100 | Approved; the account ends at -30 |

Cache hints (`BYPASS`, `REFRESH`) do not change the first row. `CacheMode.REFRESH_SESSION` in Hibernate 7.4 does refresh
the entity; 6.6 and 5.6 do not have it.

Start with [`Payments.java`](01-first-level-cache-payment/src/main/java/com/hipatiya/examples/payment/Payments.java),
then read
[`FirstLevelCacheTest.java`](01-first-level-cache-payment/src/test/java/com/hipatiya/examples/payment/FirstLevelCacheTest.java).
The tests print the SQL that Hibernate sends.

### 02-version-lock-or-update

10 items in stock, 20 buyers at once. The buyers are held back so that they all start together: the worst case, with the
same numbers on every run.

| Approach | Sold | Left in stock | |
| --- | --- | --- | --- |
| Unprotected | 20 | 9 | no errors |
| `@Version` | 1 | 9 | 19 conflicts |
| `@Version`, 3 attempts | 3 | 7 | 17 conflicts |
| `@Version`, unlimited attempts | 10 | 0 | product read 165 times |
| `PESSIMISTIC_WRITE` on the first read | 10 | 0 | 20 reads, 10 writes |
| Conditional `update` | 10 | 0 | 20 updates, no reads |

[`Orders.java`](02-version-lock-or-update/src/main/java/com/hipatiya/examples/stock/Orders.java) has the four approaches
and [`StockTest.java`](02-version-lock-or-update/src/test/java/com/hipatiya/examples/stock/StockTest.java) the tests.
They also cover a retry in the same transaction, an `update` that leaves the version alone, and deadlocks: with the
conditional `update` and with `@Version` alone.

### 03-transaction-boundary-and-pool

10 payments wait for a slow bank; the HikariCP pool has 10 connections.

| | Connections held during the bank call |
| --- | --- |
| Bank call inside one transaction | 10, and an unrelated query fails |
| Two short transactions around the call | 0 |

Connections in use after each step of one transaction:

| | `begin` | first query | `commit` |
| --- | --- | --- | --- |
| Default | 1 | 1 | 0 |
| Pool with autocommit off and `provider_disables_autocommit` | 0 | 1 | 0 |
| `DELAYED_ACQUISITION_AND_HOLD` | 1 | 1 | 1 |

[`Payments.java`](03-transaction-boundary-and-pool/src/main/java/com/hipatiya/examples/boundary/Payments.java) has both
versions of the payment. `SpringTransactionsTest` shows that a caller with its own transaction undoes the split, and
that plain JDBC outside a transaction loses its rows once the pool turns autocommit off. `OpenInViewTest` runs Spring's
own open-in-view interceptor and shows the connection still held after the commit. There is no job that asks the bank
about payments left `PENDING`; a real system needs one.

### 04-threads

An order is handed to an `@Async` method that sets its invoice number. Each thread has its own transaction.

| What the method gets | Invoice number in the table |
| --- | --- |
| The entity, after the caller committed | `null`, and no error |
| The entity, while the caller is still open | saved, by the caller's commit |
| The entity, then `merge` | saved, but a cancellation made in between is overwritten |
| The same with a `@Version` column | not saved: the merge fails, the cancellation stays |
| The id, before the caller commits | the order is not found |
| The id, after the caller commits | saved |

[`Invoices.java`](04-threads/src/main/java/com/hipatiya/examples/threads/Invoices.java) has the variants and
[`InvoiceListener.java`](04-threads/src/main/java/com/hipatiya/examples/threads/InvoiceListener.java) starts the work
after the commit. `SharedEntityManagerTest` puts two threads on one `EntityManager`. `VirtualThreadsTest` runs 200
virtual threads against a pool of 10: without a limit most queries fail, with a semaphore of 10, or on 10 platform
threads, none do. `JobPreconditionsTest` shows where the advice stops working: a cancellation during the job needs
`@Version`, an event published outside a transaction is dropped, and a semaphore inside the transaction does not help.
The pool waits only 250 ms in these tests; HikariCP's default is 30 seconds.

### 05-order-list-queries

1000 orders, each with its own customer and 5 order lines. The screen shows the newest 20 with the customer's name and
the total.

| Approach | Queries | Rows read |
| --- | --- | --- |
| Plain query, lazy associations | 41 | 140 |
| `join fetch` the lines, Hibernate 5.6 and 6.6 | 1 | 5000 |
| `join fetch` the lines, Hibernate 7.4 | 1 | 100 |
| `join fetch` the customer, lines in batches of 20 | 2 | 120 |
| Ids first, then `join fetch` for those ids | 2 | 120 |
| No entities, the database adds up the lines | 1 | 20 |

[`OrderList.java`](05-order-list-queries/src/main/java/com/hipatiya/examples/orders/OrderList.java) has the queries.
[`OrderListTest.java`](05-order-list-queries/src/test/java/com/hipatiya/examples/orders/OrderListTest.java) counts
queries and rows, and also covers eager associations and two collections in one query. `ListPitfallsTest` has the joins
that repeat an order (5.6 without `distinct`) or lose one (no customer).

### 06-bulk-insert

10,000 products written in one transaction, counted in round trips to the database (without the commit).

| Approach | Ids | Inserts | Total |
| --- | --- | --- | --- |
| `IDENTITY`, `batch_size=50` | 0 | 10000 | 10000 |
| Sequence, no batching | 200 | 10000 | 10200 |
| Sequence, `allocationSize = 1`, `batch_size=50` | 10000 | 200 | 10200 |
| Sequence, `allocationSize = 50`, `batch_size=50` | 200 | 200 | 400 |
| `StatelessSession`, only the setting, Hibernate 7.4 | 200 | 10000 | 10200 |
| `StatelessSession`, `setJdbcBatchSize(50)` | 200 | 200 | 400 |

[`ProductImport.java`](06-bulk-insert/src/main/java/com/hipatiya/examples/bulk/ProductImport.java) has the loop with
`flush()` and `clear()`.
[`BulkInsertTest.java`](06-bulk-insert/src/test/java/com/hipatiya/examples/bulk/BulkInsertTest.java) counts the trips at
the driver's socket, and also covers `order_inserts` and the ways to lose rows with `clear()`. `InsertMultipleTest`
needs Hibernate 7 and is left out of the older profiles.

### 07-second-level-cache

A product costs 100 and is in the cache (Ehcache). The price goes to 120, and the product page is opened again.

| Who changed the price | The page shows | The cache |
| --- | --- | --- |
| The same application, through the entity | 120 | gets the new price |
| The same application, JPQL update | 120 | loses every product |
| The same application, native query through Hibernate | 120 | loses everything, other entities too |
| The same application, plain JDBC | 100 | does not know |
| Another application | 100 | does not know |

Two applications are two session factories in one JVM, each with its own cache manager.
[`Checkout.java`](07-second-level-cache/src/main/java/com/hipatiya/examples/catalogue/Checkout.java) writes an order
with the cached price and with the current one, and
[`ehcache.xml`](07-second-level-cache/src/main/resources/ehcache.xml) has the regions.
[`SecondLevelCacheTest.java`](07-second-level-cache/src/test/java/com/hipatiya/examples/catalogue/SecondLevelCacheTest.java)
also sells the last unit twice from cached stock, saves an old copy over a new price, and counts the queries behind a
cached category page while products are being sold. After an import with plain JDBC, `evict(Product.class)` and
`evictAll()` fix the product page but leave a cached list as it was on Hibernate 6.6 and 7.4; `evictAllRegions()` clears
both. [`PriceImportTest.java`](07-second-level-cache/src/test/java/com/hipatiya/examples/catalogue/PriceImportTest.java)
shows why the import should also move the version and clear the cache only after the commit.

### 08-plain-crud

An admin panel that shows, lists and edits products. 1,000 products, each with a description of 5,000 characters.

| What we did | What happened |
| --- | --- |
| Multiplied the price by 1.2 for the screen, in a `@Transactional` method | The price in the table went up on every visit: 120, 144, 172 |
| The same with `@Transactional(readOnly = true)` | The table stayed at 100 |
| Listed 50 products as entities | 252 KB read |
| Listed the same 50 as a record with three columns | 1.5 KB read |
| Merged an entity built from the edit form | The description, which is not on the form, became null |
| Raised 1,000 prices one by one | 1,001 statements |
| Raised them with one `update` | 1 statement, but `@Version` does not move unless you move it |

[`ProductPage.java`](08-plain-crud/src/main/java/com/hipatiya/examples/crud/ProductPage.java) has the page and
[`ProductEdit.java`](08-plain-crud/src/main/java/com/hipatiya/examples/crud/ProductEdit.java) the form.
[`PlainCrudTest.java`](08-plain-crud/src/test/java/com/hipatiya/examples/crud/PlainCrudTest.java) also lets two people
edit the same product, without a version, with `@DynamicUpdate` and with `@Version`, and calls the read-only method from
an ordinary transaction, where `readOnly` is ignored.

The code is written to make one point clear. It is not a payment system: there is no idempotency, ledger or audit trail.

## License

[MIT](LICENSE)
