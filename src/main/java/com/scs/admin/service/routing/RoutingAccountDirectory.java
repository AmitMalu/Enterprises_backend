package com.scs.admin.service.routing;

import jakarta.persistence.EntityManager;
import jakarta.persistence.PersistenceContext;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;

/**
 * Read-only list of the accounts that can get a routing: retailers, distributors, partners, super distributors and
 * white labels. Reads only id, name and status, so the big account rows are never loaded.
 */
@Service
public class RoutingAccountDirectory {

    /** Account types in hierarchy order, with the entity and its id field. */
    public static final List<String> TYPES = List.of("WL", "SD", "PT", "DT", "RT");

    private static final Map<String, String[]> SOURCES = Map.of(
            "WL", new String[]{"WhiteLabels", "whiteLabelId"},
            "SD", new String[]{"SuperDistributor", "superDistributorId"},
            "PT", new String[]{"Partner", "partnerId"},
            "DT", new String[]{"Distributor", "distributorId"},
            "RT", new String[]{"Retailer", "retailerId"});

    public record Account(String type, String id, String name, String status) {
    }

    @PersistenceContext
    private EntityManager em;

    public static String normalizeType(String type) {
        String t = type == null ? "" : type.trim().toUpperCase(Locale.ROOT);
        if (!SOURCES.containsKey(t)) {
            throw new IllegalArgumentException("Account type must be one of " + String.join(", ", TYPES));
        }
        return t;
    }

    /** All accounts of one type, sorted by id. */
    @Transactional(readOnly = true)
    public List<Account> list(String type) {
        String t = normalizeType(type);
        String[] src = SOURCES.get(t);
        List<Object[]> rows = em.createQuery(
                        "SELECT e." + src[1] + ", e.name, e.status FROM " + src[0] + " e ORDER BY e." + src[1],
                        Object[].class)
                .getResultList();
        List<Account> out = new ArrayList<>(rows.size());
        for (Object[] r : rows) {
            out.add(new Account(t, String.valueOf(r[0]), r[1] == null ? "" : String.valueOf(r[1]),
                    r[2] == null ? "" : String.valueOf(r[2])));
        }
        return out;
    }

    /** How many accounts of one type there are. */
    @Transactional(readOnly = true)
    public long count(String type) {
        String t = normalizeType(type);
        return em.createQuery("SELECT COUNT(e) FROM " + SOURCES.get(t)[0] + " e", Long.class).getSingleResult();
    }

    /** Names for the given ids of one type (missing ids are left out). */
    @Transactional(readOnly = true)
    public Map<String, String> names(String type, Collection<String> ids) {
        if (ids == null || ids.isEmpty()) {
            return Map.of();
        }
        String t = normalizeType(type);
        String[] src = SOURCES.get(t);
        List<Object[]> rows = em.createQuery(
                        "SELECT e." + src[1] + ", e.name FROM " + src[0] + " e WHERE e." + src[1] + " IN :ids",
                        Object[].class)
                .setParameter("ids", ids)
                .getResultList();
        Map<String, String> out = new HashMap<>();
        for (Object[] r : rows) {
            out.put(String.valueOf(r[0]), r[1] == null ? "" : String.valueOf(r[1]));
        }
        return out;
    }

    /** The account's name, or null when there is no such account. */
    @Transactional(readOnly = true)
    public String name(String type, String id) {
        return names(type, List.of(id)).get(id);
    }
}
