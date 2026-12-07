package com.diewei.application.billing;

import java.util.List;

/** 额度流水分页（契约 {@code QuotaTransactionList}）。 */
public record QuotaTransactionListView(List<QuotaTransactionView> items,
                                       String nextCursor,
                                       boolean hasMore) {
}
