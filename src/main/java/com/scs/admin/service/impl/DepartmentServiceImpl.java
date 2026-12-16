package com.scs.admin.service.impl;

import com.scs.admin.dto.FieldErrorDetailsDTO;
import com.scs.admin.dto.employee.EmployeeDtos.DepartmentRequest;
import com.scs.admin.dto.employee.EmployeeDtos.DepartmentResponse;
import com.scs.admin.entities.AdminUser;
import com.scs.admin.entities.DepartmentMaster;
import com.scs.admin.entities.DepartmentScopeType;
import com.scs.admin.entities.EmployeeProfile;
import com.scs.admin.entities.UserDetails;
import com.scs.admin.exception.CustomValidationException;
import com.scs.admin.exception.EmployeeApiException;
import com.scs.admin.repositories.AdminUserRepository;
import com.scs.admin.repositories.DepartmentMasterRepository;
import com.scs.admin.repositories.EmployeeProfileRepository;
import com.scs.admin.repositories.UserDetailsRepository;
import com.scs.admin.service.DepartmentService;
import com.scs.admin.util.PermissionCodes;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@Slf4j
public class DepartmentServiceImpl implements DepartmentService {

    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,19}$");

    private final DepartmentMasterRepository departmentRepository;
    private final EmployeeProfileRepository profileRepository;
    private final AdminUserRepository adminUserRepository;
    private final UserDetailsRepository userDetailsRepository;
    private final EmployeeCallerResolver callerResolver;
    private final EmployeeSessionGuard sessionGuard;

    @Value("${employee.blocked-menu-codes:}")
    private List<String> blockedMenuCodes;

    @Autowired
    public DepartmentServiceImpl(DepartmentMasterRepository departmentRepository,
                                 EmployeeProfileRepository profileRepository,
                                 AdminUserRepository adminUserRepository,
                                 UserDetailsRepository userDetailsRepository,
                                 EmployeeCallerResolver callerResolver,
                                 EmployeeSessionGuard sessionGuard) {
        this.departmentRepository = departmentRepository;
        this.profileRepository = profileRepository;
        this.adminUserRepository = adminUserRepository;
        this.userDetailsRepository = userDetailsRepository;
        this.callerResolver = callerResolver;
        this.sessionGuard = sessionGuard;
    }

    @Override
    @Transactional(readOnly = true)
    public List<DepartmentResponse> list(String scope, boolean includeInactive) {
        if (includeInactive) {
            callerResolver.requireSuperAdmin();
        }

        List<DepartmentMaster> departments;
        if (scope != null && !scope.isBlank()) {
            DepartmentScopeType type = parseScope(scope);
            departments = departmentRepository.findAllByOrderByNameAsc().stream()
                    .filter(d -> d.getScopes().contains(type))
                    .toList();
        } else {
            departments = departmentRepository.findAllByOrderByNameAsc();
        }
        if (!includeInactive) {
            departments = departments.stream().filter(DepartmentMaster::isActive).toList();
        }

        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : profileRepository.countByDepartment(null)) {
            counts.put((Long) row[0], (Long) row[1]);
        }
        return departments.stream().map(d -> toResponse(d, counts.getOrDefault(d.getId(), 0L))).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DepartmentResponse create(DepartmentRequest request) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireSuperAdmin();
        if (request == null) {
            throw EmployeeApiException.badRequest("Request body is required.");
        }

        List<FieldErrorDetailsDTO> errors = new ArrayList<>();
        String code = request.code() == null ? null : request.code().trim().toUpperCase(Locale.ROOT);
        if (code == null || !CODE.matcher(code).matches()) {
            errors.add(new FieldErrorDetailsDTO("code", "Code must be 2-20 characters: capital letters, digits or underscore, starting with a letter."));
        } else if (departmentRepository.existsByCode(code)) {
            errors.add(new FieldErrorDetailsDTO("code", "This code is already used."));
        }
        Set<DepartmentScopeType> scopes = parseScopes(request.scopes(), errors);
        validateCommon(request, errors);
        String permissions = validatePermissions(request.defaultPermissions(), errors);
        if (!errors.isEmpty()) {
            throw new CustomValidationException(errors);
        }

        DepartmentMaster d = new DepartmentMaster();
        d.setCode(code);
        d.setName(request.name().trim());
        d.setDescription(blankToNull(request.description()));
        d.setDefaultPermissions(permissions);
        d.setScopes(scopes);
        d.setActive(request.active() == null || request.active());
        d.setCreatedBy(caller.hierarchyId());
        d = departmentRepository.save(d);
        return toResponse(d, 0);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public DepartmentResponse update(Long id, DepartmentRequest request) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireSuperAdmin();
        if (request == null) {
            throw EmployeeApiException.badRequest("Request body is required.");
        }
        DepartmentMaster d = departmentRepository.findById(id)
                .orElseThrow(() -> EmployeeApiException.notFound("Department not found."));

        List<FieldErrorDetailsDTO> errors = new ArrayList<>();
        if (request.code() != null && !request.code().trim().equalsIgnoreCase(d.getCode())) {
            errors.add(new FieldErrorDetailsDTO("code", "The code cannot be changed."));
        }
        Set<DepartmentScopeType> scopes = parseScopes(request.scopes(), errors);
        validateCommon(request, errors);
        String permissions = validatePermissions(request.defaultPermissions(), errors);
        if (!errors.isEmpty()) {
            throw new CustomValidationException(errors);
        }

        String oldPreset = d.getDefaultPermissions() == null ? "" : d.getDefaultPermissions();
        d.setName(request.name().trim());
        d.setDescription(blankToNull(request.description()));
        d.setDefaultPermissions(permissions);
        d.setScopes(scopes);
        if (request.active() != null) {
            d.setActive(request.active());
        }
        d.setEditedBy(caller.hierarchyId());
        d = departmentRepository.save(d);

        long updatedEmployees = 0;
        if (Boolean.TRUE.equals(request.applyToEmployees()) && !oldPreset.equals(permissions == null ? "" : permissions)) {
            updatedEmployees = pushPresetToEmployees(d, caller.hierarchyId());
        }
        log.info("Department {} updated by {}; preset pushed to {} employee(s)", d.getCode(), caller.hierarchyId(), updatedEmployees);
        return toResponse(d, profileRepository.findByDepartment_Id(d.getId()).size());
    }

    /** Re-applies the department preset (plus each employee's own extra/removed menus) to every employee in it. */
    private long pushPresetToEmployees(DepartmentMaster department, String editor) {
        long count = 0;
        for (EmployeeProfile profile : profileRepository.findByDepartment_Id(department.getId())) {
            String joined = PermissionCodes.join(PermissionCodes.effective(
                    PermissionCodes.parse(department.getDefaultPermissions()),
                    PermissionCodes.parse(profile.getExtraPermissions()),
                    PermissionCodes.parse(profile.getRemovedPermissions())));
            AdminUser adminUser = adminUserRepository.findById(profile.getAdminUserId()).orElse(null);
            UserDetails user = userDetailsRepository.findByHierarchyId(profile.getAdminUserId()).orElse(null);
            if (adminUser == null || user == null) {
                continue;
            }
            adminUser.setPermission(joined);
            adminUser.setEditedBy(editor);
            user.setPermission(joined);
            user.setEditedBy(editor);
            adminUserRepository.save(adminUser);
            userDetailsRepository.save(user);
            sessionGuard.invalidate(profile.getAdminUserId());
            count++;
        }
        return count;
    }

    // ------------------------------------------------------------------------------------ validation

    private void validateCommon(DepartmentRequest request, List<FieldErrorDetailsDTO> errors) {
        if (request.name() == null || request.name().trim().length() < 2 || request.name().trim().length() > 100) {
            errors.add(new FieldErrorDetailsDTO("name", "Name must be 2-100 characters."));
        }
        if (request.description() != null && request.description().length() > 255) {
            errors.add(new FieldErrorDetailsDTO("description", "Description is too long (255 characters at most)."));
        }
    }

    /** Returns the joined, sorted permission string (null when empty). */
    private String validatePermissions(String csv, List<FieldErrorDetailsDTO> errors) {
        Set<String> codes = PermissionCodes.parse(csv);
        List<String> bad = PermissionCodes.invalid(codes);
        if (!bad.isEmpty()) {
            errors.add(new FieldErrorDetailsDTO("defaultPermissions", "Invalid permission code(s): " + String.join(", ", bad)));
            return null;
        }
        Set<String> blocked = blockedMenuCodes == null ? Set.of()
                : blockedMenuCodes.stream().map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
        for (String code : codes) {
            if (blocked.contains(PermissionCodes.menuOf(code))) {
                errors.add(new FieldErrorDetailsDTO("defaultPermissions", "Menu " + PermissionCodes.menuOf(code)
                        + " cannot be given to employees."));
                return null;
            }
        }
        return codes.isEmpty() ? null : PermissionCodes.join(codes);
    }

    private Set<DepartmentScopeType> parseScopes(List<String> raw, List<FieldErrorDetailsDTO> errors) {
        Set<DepartmentScopeType> scopes = new LinkedHashSet<>();
        if (raw != null) {
            for (String s : raw) {
                try {
                    scopes.add(parseScope(s));
                } catch (EmployeeApiException e) {
                    errors.add(new FieldErrorDetailsDTO("scopes", e.getMessage()));
                }
            }
        }
        if (scopes.isEmpty() && errors.stream().noneMatch(e -> "scopes".equals(e.getField()))) {
            errors.add(new FieldErrorDetailsDTO("scopes", "Choose at least one place where this department is used."));
        }
        return scopes;
    }

    private DepartmentScopeType parseScope(String scope) {
        try {
            return DepartmentScopeType.valueOf(scope.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            throw EmployeeApiException.badRequest("\"" + scope + "\" is not a valid scope. Use EMPLOYEE, CHARGEBACK or INVOICE.");
        }
    }

    private DepartmentResponse toResponse(DepartmentMaster d, long employeeCount) {
        return new DepartmentResponse(d.getId(), d.getCode(), d.getName(), d.getDescription(),
                d.getDefaultPermissions() == null ? "" : d.getDefaultPermissions(),
                d.getScopes().stream().map(Enum::name).sorted().toList(), d.isActive(), employeeCount);
    }

    private static String blankToNull(String s) {
        return s == null || s.trim().isEmpty() ? null : s.trim();
    }
}
