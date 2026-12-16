package com.scs.admin.entities;

/**
 * Where a department is offered in a dropdown. One department can carry several tags,
 * so the employee form, the chargeback screens and the invoice screens each list only their own.
 */
public enum DepartmentScopeType {
    EMPLOYEE,
    CHARGEBACK,
    INVOICE
}
