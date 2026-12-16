package com.scs.admin.config;

import com.scs.admin.entities.DepartmentMaster;
import com.scs.admin.entities.DepartmentScopeType;
import com.scs.admin.entities.ShiftMaster;
import com.scs.admin.repositories.DepartmentMasterRepository;
import com.scs.admin.repositories.ShiftMasterRepository;
import jakarta.annotation.PostConstruct;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Component;

import java.time.LocalTime;
import java.util.Set;

/**
 * Starting departments and shifts for Employee Management. Only runs when the tables are empty, so anything a
 * SuperAdmin changes or adds later is never overwritten.
 *
 * The permission presets are menu codes (menu position + sub-menu position in the admin portal sidebar).
 * They are a sensible starting point and can be changed on the Departments screen:
 *   01 Network, 02 Funding, 03 Schemes, 04 Reports, 05 Masters, 06 Notifications, 07 Support, 08 My Account,
 *   09 Activity Logs, 10 Monitoring, 11 Employee Management (never given to employees).
 */
@Component
@RequiredArgsConstructor
@Slf4j
public class EmployeeMasterDataInitializer {

    private final DepartmentMasterRepository departmentRepository;
    private final ShiftMasterRepository shiftRepository;

    @PostConstruct
    public void seed() {
        try {
            if (departmentRepository.count() == 0) {
                // Operations: view the network, look transactions up, handle support tickets
                department("OPS", "Operations", "Ops & Support",
                        "0105,0401,0402,0403,0701,0801", Set.of(DepartmentScopeType.EMPLOYEE));
                // Accounts: prefund, wallet, settlements and the finance reports
                department("ACCOUNTS", "Accounts", "Finance & Payouts",
                        "0201,0202,0204,0206,0207,0401,0404,0405,0406,0407,0408,0409,0801",
                        Set.of(DepartmentScopeType.EMPLOYEE, DepartmentScopeType.INVOICE));
                // KYC: approvals and KYC queues
                department("KYC", "KYC", "Verification & Onboarding",
                        "0102,0103,0104,0105,0107,0108,0701,0801", Set.of(DepartmentScopeType.EMPLOYEE));
                // Sales: create and map the network, schemes
                department("SALES", "Sales", "Growth & Business",
                        "0101,0102,0103,0105,0106,0301,0303,0401,0801", Set.of(DepartmentScopeType.EMPLOYEE));
                log.info("Employee departments seeded");
            }
            if (shiftRepository.count() == 0) {
                shift("MORNING", "Morning", LocalTime.of(9, 0), LocalTime.of(18, 0), false);
                shift("EVENING", "Evening", LocalTime.of(14, 0), LocalTime.of(23, 0), false);
                shift("NIGHT", "Night", LocalTime.of(22, 0), LocalTime.of(6, 0), false);
                shift("FULL24", "24x7", null, null, true);
                log.info("Employee shifts seeded");
            }
        } catch (Exception e) {
            // never stop the application from starting because of the starting data
            log.error("Could not seed the Employee Management starting data: {}", e.getMessage(), e);
        }
    }

    private void department(String code, String name, String description, String permissions,
                            Set<DepartmentScopeType> scopes) {
        DepartmentMaster d = new DepartmentMaster();
        d.setCode(code);
        d.setName(name);
        d.setDescription(description);
        d.setDefaultPermissions(permissions);
        d.getScopes().addAll(scopes);
        d.setCreatedBy("SYSTEM");
        departmentRepository.save(d);
    }

    private void shift(String code, String name, LocalTime start, LocalTime end, boolean alwaysOpen) {
        ShiftMaster s = new ShiftMaster();
        s.setCode(code);
        s.setName(name);
        s.setStartTime(start);
        s.setEndTime(end);
        s.setAlwaysOpen(alwaysOpen);
        s.setCreatedBy("SYSTEM");
        shiftRepository.save(s);
    }
}
