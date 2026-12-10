package com.scs.admin.service.monitoring;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;

import java.math.BigDecimal;
import java.sql.Date;
import java.sql.Time;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.util.*;

/**
 * READ ONLY access to the existing account transaction tables. Only SELECT statements by primary key (id) are run
 * here, so the tables are never changed or locked and every query uses the primary-key index. Table and column
 * names are fixed constants below, never user input.
 */
@Service
public class MonitoringSourceReader {

    /** One account transaction table. */
    public record Source(String table, String accountType, String accountColumn, String wallet) {
    }

    public static final List<Source> SOURCES = List.of(
            new Source("retailer_prepaid_transaction_details", "RT", "retailer_id", "PREPAID"),
            new Source("retailer_postpaid_transaction_details", "RT", "retailer_id", "POSTPAID"),
            new Source("distributor_prepaid_transaction_details", "DT", "distributor_id", "PREPAID"),
            new Source("distributor_postpaid_transaction_details", "DT", "distributor_id", "POSTPAID"),
            new Source("partner_prepaid_transaction_details", "PT", "partner_id", "PREPAID"),
            new Source("partner_postpaid_transaction_details", "PT", "partner_id", "POSTPAID"),
            new Source("super_distributor_prepaid_transaction_details", "SD", "super_distributor_id", "PREPAID"),
            new Source("super_distributor_postpaid_transaction_details", "SD", "super_distributor_id", "POSTPAID"),
            new Source("white_label_prepaid_transaction_details", "WL", "white_label_id", "PREPAID"),
            new Source("white_label_postpaid_transaction_details", "WL", "white_label_id", "POSTPAID"));

    /** One row as read from a transaction table. */
    public record Row(long id, String accountId, LocalDateTime occurredAt, BigDecimal amount, String status,
                      String service, String action, String subProduct, String transactionId) {
    }

    @PersistenceContext
    private EntityManager em;

    /** The highest row id in the table today (0 when empty). */
    public long maxId(Source s) {
        Object v = em.createNativeQuery("SELECT COALESCE(MAX(id), 0) FROM " + s.table()).getSingleResult();
        return ((Number) v).longValue();
    }

    /** Rows with id above afterId, oldest first, at most limit rows. */
    public List<Row> rowsAfter(Source s, long afterId, int limit) {
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("SELECT id, " + s.accountColumn()
                        + ", date_of_transaction, time_of_transaction, amount, tran_status, service, "
                        + "action_on_balance_amount, sub_product_name, transaction_id FROM " + s.table()
                        + " WHERE id > :after ORDER BY id LIMIT " + Math.max(1, limit))
                .setParameter("after", afterId)
                .getResultList();
        List<Row> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            out.add(new Row(((Number) r[0]).longValue(), str(r[1]), when(r[2], r[3]),
                    r[4] == null ? null : new BigDecimal(r[4].toString()), str(r[5]), str(r[6]), str(r[7]),
                    str(r[8]), str(r[9])));
        }
        return out;
    }

    /** Current tran_status of the given row ids (ids not found are left out). */
    public Map<Long, String> statuses(Source s, Collection<Long> ids) {
        if (ids.isEmpty()) {
            return Map.of();
        }
        @SuppressWarnings("unchecked")
        List<Object[]> rows = em.createNativeQuery("SELECT id, tran_status FROM " + s.table() + " WHERE id IN (:ids)")
                .setParameter("ids", ids)
                .getResultList();
        Map<Long, String> out = new HashMap<>();
        for (Object[] r : rows) {
            out.put(((Number) r[0]).longValue(), str(r[1]));
        }
        return out;
    }

    private static String str(Object o) {
        return o == null ? null : o.toString();
    }

    private static LocalDateTime when(Object date, Object time) {
        LocalDate d = date instanceof Date sd ? sd.toLocalDate()
                : date instanceof LocalDate ld ? ld : date == null ? null : LocalDate.parse(date.toString());
        if (d == null) {
            return LocalDateTime.now();
        }
        LocalTime t = time instanceof Time st ? st.toLocalTime()
                : time instanceof LocalTime lt ? lt : time == null ? LocalTime.MIDNIGHT : LocalTime.parse(time.toString());
        return LocalDateTime.of(d, t);
    }
}
