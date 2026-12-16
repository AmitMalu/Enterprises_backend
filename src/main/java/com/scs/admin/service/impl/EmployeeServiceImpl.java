package com.scs.admin.service.impl;

import com.scs.admin.commons.CommonFunctions;
import com.scs.admin.dto.FieldErrorDetailsDTO;
import com.scs.admin.dto.employee.EmployeeDtos.*;
import com.scs.admin.entities.*;
import com.scs.admin.exception.CustomValidationException;
import com.scs.admin.exception.EmployeeApiException;
import com.scs.admin.repositories.*;
import com.scs.admin.request.HierarchyRegistrationRequest;
import com.scs.admin.service.EmployeeService;
import com.scs.admin.service.HierarchyAccessService;
import com.scs.admin.util.IdGenerator;
import com.scs.admin.util.PermissionCodes;
import com.scs.admin.util.ShiftRules;
import com.scs.admin.util.TemporaryPassword;
import jakarta.persistence.criteria.Predicate;
import jakarta.servlet.http.HttpServletRequest;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.Page;
import org.springframework.data.domain.PageRequest;
import org.springframework.data.domain.Sort;
import org.springframework.data.jpa.domain.Specification;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.context.request.RequestContextHolder;
import org.springframework.web.context.request.ServletRequestAttributes;

import java.time.DayOfWeek;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.time.ZoneId;
import java.util.*;
import java.util.regex.Pattern;
import java.util.stream.Collectors;

@Service
@Slf4j
public class EmployeeServiceImpl implements EmployeeService {

    private static final Pattern NAME = Pattern.compile("^\\p{L}[\\p{L} .'-]{1,99}$");
    private static final Pattern EMAIL = Pattern.compile("^[A-Za-z0-9._%+-]+@[A-Za-z0-9.-]+\\.[A-Za-z]{2,}$");
    private static final Pattern MOBILE = Pattern.compile("^\\d{10}$");

    private static final String DEFAULT_ADMIN_ABBREVIATION = "AD"; // same id scheme as the existing Admin User screen
    private static final int MAX_PAGE_SIZE = 100;
    private static final int MAX_OVERRIDE_DAYS_AHEAD = 30;

    private final EmployeeProfileRepository profileRepository;
    private final EmployeeShiftOverrideRepository overrideRepository;
    private final DepartmentMasterRepository departmentRepository;
    private final ShiftMasterRepository shiftRepository;
    private final AdminUserRepository adminUserRepository;
    private final AdminRepository adminRepository;
    private final UserDetailsRepository userDetailsRepository;
    private final IdGenerator idGenerator;
    private final HierarchyAccessService hierarchyAccessService;
    private final PhoneNumberValidationService phoneNumberValidationService;
    private final PasswordEncoder passwordEncoder;
    private final EmployeeNotificationService notificationService;
    private final EmployeeSessionGuard sessionGuard;
    private final EmployeeCallerResolver callerResolver;
    private final CommonFunctions commonFunctions;

    @Value("${employee.shift.timezone:Asia/Kolkata}")
    private String timezone;

    /** Two-digit menu codes an employee can never be given (for example the Employee Management menu itself). */
    @Value("${employee.blocked-menu-codes:}")
    private List<String> blockedMenuCodes;

    @Autowired
    public EmployeeServiceImpl(EmployeeProfileRepository profileRepository,
                               EmployeeShiftOverrideRepository overrideRepository,
                               DepartmentMasterRepository departmentRepository,
                               ShiftMasterRepository shiftRepository,
                               AdminUserRepository adminUserRepository,
                               AdminRepository adminRepository,
                               UserDetailsRepository userDetailsRepository,
                               IdGenerator idGenerator,
                               HierarchyAccessService hierarchyAccessService,
                               PhoneNumberValidationService phoneNumberValidationService,
                               PasswordEncoder passwordEncoder,
                               EmployeeNotificationService notificationService,
                               EmployeeSessionGuard sessionGuard,
                               EmployeeCallerResolver callerResolver,
                               CommonFunctions commonFunctions) {
        this.profileRepository = profileRepository;
        this.overrideRepository = overrideRepository;
        this.departmentRepository = departmentRepository;
        this.shiftRepository = shiftRepository;
        this.adminUserRepository = adminUserRepository;
        this.adminRepository = adminRepository;
        this.userDetailsRepository = userDetailsRepository;
        this.idGenerator = idGenerator;
        this.hierarchyAccessService = hierarchyAccessService;
        this.phoneNumberValidationService = phoneNumberValidationService;
        this.passwordEncoder = passwordEncoder;
        this.notificationService = notificationService;
        this.sessionGuard = sessionGuard;
        this.callerResolver = callerResolver;
        this.commonFunctions = commonFunctions;
    }

    // =========================================================================================== create

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EmployeeActionResponse create(CreateEmployeeRequest request) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        LocalDateTime requestTime = LocalDateTime.now();

        List<FieldErrorDetailsDTO> errors = new ArrayList<>();
        if (request == null) {
            throw EmployeeApiException.badRequest("Request body is required.");
        }

        String name = clean(request.name());
        String email = clean(request.email()) == null ? null : clean(request.email()).toLowerCase(Locale.ROOT);
        String mobile = clean(request.mobileNumber());
        validateName(name, errors);
        validateEmail(email, errors);
        validateMobile(mobile, errors);
        validateDesignation(request.designation(), errors);

        DepartmentMaster department = resolveDepartment(request.departmentId(), errors);
        ShiftMaster shift = resolveShift(request.shiftId(), errors);

        LocalDate joiningDate = request.joiningDate() == null ? today() : request.joiningDate();
        validateJoiningDate(joiningDate, errors);

        List<String> weeklyOff = normalizeWeeklyOff(request.weeklyOff(), errors);

        Set<String> extra = PermissionCodes.parse(request.extraPermissions());
        Set<String> removed = PermissionCodes.parse(request.removedPermissions());
        validatePermissionCodes(extra, "extraPermissions", errors);
        validatePermissionCodes(removed, "removedPermissions", errors);

        String parentAccount = resolveParentAccount(caller, request.parentAccount(), errors);

        if (errors.isEmpty()) {
            checkDuplicates(mobile, email, errors);
        }
        if (!errors.isEmpty()) {
            throw new CustomValidationException(errors);
        }

        // ---- the login account (AdminUser + UserDetails), same shape the Admin User screen creates
        String adminUserId = idGenerator.generateHierarchyEntityId("Admin User", DEFAULT_ADMIN_ABBREVIATION);
        String employeeCode = idGenerator.generateEmployeeCode();
        String temporaryPassword = TemporaryPassword.generate();
        String passwordHash = passwordEncoder.encode(temporaryPassword);
        String ip = clientIp();

        Set<String> effective = PermissionCodes.effective(
                PermissionCodes.parse(department.getDefaultPermissions()), extra, removed);
        String permissionString = PermissionCodes.join(effective);

        AdminUser adminUser = new AdminUser();
        adminUser.setId(adminUserId);
        adminUser.setParentAccount(parentAccount);
        adminUser.setAbbreviation("AU");
        adminUser.setName(name);
        adminUser.setMobileNumber(mobile);
        adminUser.setUsername(employeeCode);
        adminUser.setPassword(passwordHash);
        adminUser.setEmailId(email);
        adminUser.setEmailVerified(false);
        adminUser.setAdd(new Address());      // empty address: the entity fills "N/A"
        adminUser.setCreatedBy(caller.hierarchyId());
        adminUser.setCreatedByIPAddress(ip);
        adminUser.setPermission(permissionString);
        adminUserRepository.save(adminUser);

        hierarchyAccessService.registerHierarchyNode(HierarchyRegistrationRequest.builder()
                .hierarchyId(adminUserId)
                .hierarchyType("AU")
                .parentHierarchyId(parentAccount)
                .build());

        UserDetails user = new UserDetails();
        user.setHierarchyId(adminUserId);
        user.setParentAccount(parentAccount);
        user.setHierarchyCode("AU");
        user.setMobileNumber(mobile);
        user.setLoginUserName(employeeCode);
        user.setLoginPassword(passwordHash);
        user.setEmailId(email);
        user.setCreatedBy(caller.hierarchyId());
        user.setEditedBy(caller.hierarchyId());
        user.setUserStatus("Active");
        user.setUserLoginStatus(false);
        user.setChannel("web");
        user.setPermission(permissionString);
        user.setMustChangePassword(true);
        userDetailsRepository.save(user);

        // ---- the employee side
        EmployeeProfile profile = new EmployeeProfile();
        profile.setAdminUserId(adminUserId);
        profile.setParentAccount(parentAccount);
        profile.setEmployeeCode(employeeCode);
        profile.setFullName(name);
        profile.setEmail(email);
        profile.setMobileNumber(mobile);
        profile.setDepartment(department);
        profile.setShift(shift);
        profile.setDesignation(clean(request.designation()));
        profile.setJoiningDate(joiningDate);
        profile.setStatus(EmployeeStatus.ACTIVE);
        profile.setWeeklyOff(String.join(",", weeklyOff));
        profile.setExtraPermissions(PermissionCodes.join(extra));
        profile.setRemovedPermissions(PermissionCodes.join(removed));
        profile.setCreatedBy(caller.hierarchyId());
        profile = profileRepository.save(profile);

        audit("EMPLOYEE_CREATE", caller, employeeCode + " " + adminUserId + " dept=" + department.getCode(), requestTime);

        EmployeeNotificationService.Result sent = notificationService.sendTemporaryPassword(profile, temporaryPassword, false);
        List<String> warnings = new ArrayList<>();
        if (!sent.emailRequested()) {
            warnings.add("The email with the temporary password could not be sent. Use \"Reset password\" to try again.");
        }
        if (!sent.smsRequested() && sent.smsNote() != null) {
            warnings.add(sent.smsNote());
        }
        return new EmployeeActionResponse(toResponse(profile, user), sent.emailRequested(), sent.smsRequested(),
                sent.smsNote(), warnings);
    }

    // =========================================================================================== read

    @Override
    @Transactional(readOnly = true)
    public Page<EmployeeResponse> list(int page, int size, String search, Long departmentId, String status, Long shiftId) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();

        EmployeeStatus statusFilter = null;
        if (status != null && !status.isBlank() && !"ALL".equalsIgnoreCase(status)) {
            statusFilter = parseStatus(status);
        }

        EmployeeStatus finalStatus = statusFilter;
        String like = search == null || search.isBlank() ? null : "%" + escapeLike(search.trim().toLowerCase(Locale.ROOT)) + "%";

        Specification<EmployeeProfile> spec = (root, query, cb) -> {
            List<Predicate> p = new ArrayList<>();
            if (caller.parentScope() != null) {
                p.add(cb.equal(root.get("parentAccount"), caller.parentScope()));
            }
            if (departmentId != null) {
                p.add(cb.equal(root.get("department").get("id"), departmentId));
            }
            if (shiftId != null) {
                p.add(cb.equal(root.get("shift").get("id"), shiftId));
            }
            if (finalStatus != null) {
                p.add(cb.equal(root.get("status"), finalStatus));
            }
            if (like != null) {
                p.add(cb.or(
                        cb.like(cb.lower(root.get("fullName")), like, '\\'),
                        cb.like(cb.lower(root.get("employeeCode")), like, '\\'),
                        cb.like(cb.lower(root.get("email")), like, '\\'),
                        cb.like(root.get("mobileNumber"), like, '\\')));
            }
            return cb.and(p.toArray(new Predicate[0]));
        };

        PageRequest pageable = PageRequest.of(Math.max(page, 0), Math.min(Math.max(size, 1), MAX_PAGE_SIZE),
                Sort.by(Sort.Direction.DESC, "createdOn").and(Sort.by(Sort.Direction.DESC, "id")));
        return profileRepository.findAll(spec, pageable).map(p -> toResponse(p, null));
    }

    @Override
    @Transactional(readOnly = true)
    public EmployeeSummary summary() {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        String scope = caller.parentScope();

        Map<Long, Long> counts = new HashMap<>();
        for (Object[] row : profileRepository.countByDepartment(scope)) {
            counts.put((Long) row[0], (Long) row[1]);
        }

        List<DepartmentCount> departments = departmentRepository.findActiveByScope(DepartmentScopeType.EMPLOYEE).stream()
                .map(d -> new DepartmentCount(d.getId(), d.getCode(), d.getName(), d.getDescription(),
                        counts.getOrDefault(d.getId(), 0L)))
                .toList();

        long active = profileRepository.countByStatus(scope, EmployeeStatus.ACTIVE);
        long inactive = profileRepository.countByStatus(scope, EmployeeStatus.INACTIVE);
        long suspended = profileRepository.countByStatus(scope, EmployeeStatus.SUSPENDED);
        return new EmployeeSummary(active + inactive + suspended, active, inactive, suspended, departments);
    }

    @Override
    @Transactional(readOnly = true)
    public EmployeeResponse get(Long id) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        EmployeeProfile profile = findScoped(id, caller);
        return toResponse(profile, userDetailsRepository.findByHierarchyId(profile.getAdminUserId()).orElse(null));
    }

    @Override
    @Transactional(readOnly = true)
    public List<AdminOption> adminOptions() {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        if (!caller.superAdmin()) {
            Admin self = adminRepository.findById(caller.hierarchyId()).orElse(null);
            return List.of(new AdminOption(caller.hierarchyId(), self == null ? caller.hierarchyId() : self.getName()));
        }
        return adminRepository.findAll().stream()
                .map(a -> new AdminOption(a.getId(), a.getName()))
                .sorted(Comparator.comparing(AdminOption::id))
                .toList();
    }

    // =========================================================================================== update

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EmployeeActionResponse update(Long id, UpdateEmployeeRequest request) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        LocalDateTime requestTime = LocalDateTime.now();
        EmployeeProfile profile = findScoped(id, caller);
        if (request == null) {
            throw EmployeeApiException.badRequest("Request body is required.");
        }

        AdminUser adminUser = adminUserRepository.findById(profile.getAdminUserId())
                .orElseThrow(() -> EmployeeApiException.notFound("Login account of the employee was not found."));
        UserDetails user = userDetailsRepository.findByHierarchyId(profile.getAdminUserId())
                .orElseThrow(() -> EmployeeApiException.notFound("Login details of the employee were not found."));

        List<FieldErrorDetailsDTO> errors = new ArrayList<>();
        List<String> warnings = new ArrayList<>();
        boolean permissionsChanged = false;

        if (request.name() != null) {
            String name = clean(request.name());
            validateName(name, errors);
            if (errors.isEmpty()) {
                profile.setFullName(name);
                adminUser.setName(name);
            }
        }
        if (request.email() != null) {
            String email = clean(request.email()) == null ? null : clean(request.email()).toLowerCase(Locale.ROOT);
            validateEmail(email, errors);
            if (errors.isEmpty() && !email.equalsIgnoreCase(profile.getEmail())) {
                Optional<UserDetails> other = userDetailsRepository.findByEmailId(email);
                if (other.isPresent() && !profile.getAdminUserId().equals(other.get().getHierarchyId())) {
                    errors.add(new FieldErrorDetailsDTO("email", "This email is already used by another user."));
                } else {
                    profile.setEmail(email);
                    adminUser.setEmailId(email);
                    user.setEmailId(email);
                }
            }
        }
        if (request.designation() != null) {
            validateDesignation(request.designation(), errors);
            profile.setDesignation(clean(request.designation()));
        }
        if (request.joiningDate() != null) {
            validateJoiningDate(request.joiningDate(), errors);
            profile.setJoiningDate(request.joiningDate());
        }
        if (request.shiftId() != null) {
            ShiftMaster shift = resolveShift(request.shiftId(), errors);
            if (shift != null) {
                profile.setShift(shift);
            }
        }
        if (request.weeklyOff() != null) {
            profile.setWeeklyOff(String.join(",", normalizeWeeklyOff(request.weeklyOff(), errors)));
        }
        if (request.departmentId() != null && !request.departmentId().equals(profile.getDepartment().getId())) {
            DepartmentMaster department = resolveDepartment(request.departmentId(), errors);
            if (department != null) {
                profile.setDepartment(department);
                permissionsChanged = true;
                warnings.add("Department changed to " + department.getName()
                        + ": its permission preset was applied"
                        + (hasManualChanges(profile) ? " and the manual permission changes were kept." : "."));
            }
        }
        if (!errors.isEmpty()) {
            throw new CustomValidationException(errors);
        }

        profile.setEditedBy(caller.hierarchyId());
        adminUser.setEditedBy(caller.hierarchyId());
        user.setEditedBy(caller.hierarchyId());
        if (permissionsChanged) {
            applyPermissions(profile, adminUser, user);
        }
        adminUserRepository.save(adminUser);
        userDetailsRepository.save(user);
        profile = profileRepository.save(profile);

        sessionGuard.invalidate(profile.getAdminUserId());
        audit("EMPLOYEE_UPDATE", caller, profile.getEmployeeCode(), requestTime);
        return new EmployeeActionResponse(toResponse(profile, user), false, false, null, warnings);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EmployeeResponse changeStatus(Long id, StatusChangeRequest request) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        LocalDateTime requestTime = LocalDateTime.now();
        EmployeeProfile profile = findScoped(id, caller);
        if (request == null || request.status() == null) {
            throw EmployeeApiException.badRequest("status is required.");
        }
        EmployeeStatus target = parseStatus(request.status());

        AdminUser adminUser = adminUserRepository.findById(profile.getAdminUserId())
                .orElseThrow(() -> EmployeeApiException.notFound("Login account of the employee was not found."));
        UserDetails user = userDetailsRepository.findByHierarchyId(profile.getAdminUserId())
                .orElseThrow(() -> EmployeeApiException.notFound("Login details of the employee were not found."));

        profile.setStatus(target);
        switch (target) {
            case ACTIVE -> {
                user.setUserStatus("Active");
                user.setIsBlocked(false);
                user.setFailedAttempts(0);
                user.setLockTime(null);
                adminUser.setStatus(true);
                profile.setExitDate(null);
            }
            case INACTIVE -> {
                user.setUserStatus("Inactive");
                user.setUserLoginStatus(false);
                adminUser.setStatus(false);
                profile.setExitDate(request.exitDate() == null ? today() : request.exitDate());
            }
            case SUSPENDED -> {
                user.setUserStatus("Suspended");
                user.setUserLoginStatus(false);
                adminUser.setStatus(false);
            }
        }

        profile.setEditedBy(caller.hierarchyId());
        adminUser.setEditedBy(caller.hierarchyId());
        user.setEditedBy(caller.hierarchyId());
        adminUserRepository.save(adminUser);
        userDetailsRepository.save(user);
        profile = profileRepository.save(profile);

        sessionGuard.invalidate(profile.getAdminUserId());
        audit("EMPLOYEE_STATUS_" + target.name(), caller,
                profile.getEmployeeCode() + (request.reason() == null ? "" : " reason=" + request.reason()), requestTime);
        return toResponse(profile, user);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EmployeeActionResponse resetPassword(Long id) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        LocalDateTime requestTime = LocalDateTime.now();
        EmployeeProfile profile = findScoped(id, caller);
        if (profile.getStatus() != EmployeeStatus.ACTIVE) {
            throw EmployeeApiException.badRequest("Activate the employee before resetting the password.");
        }

        AdminUser adminUser = adminUserRepository.findById(profile.getAdminUserId())
                .orElseThrow(() -> EmployeeApiException.notFound("Login account of the employee was not found."));
        UserDetails user = userDetailsRepository.findByHierarchyId(profile.getAdminUserId())
                .orElseThrow(() -> EmployeeApiException.notFound("Login details of the employee were not found."));

        String temporaryPassword = TemporaryPassword.generate();
        String hash = passwordEncoder.encode(temporaryPassword);
        adminUser.setPassword(hash);
        adminUser.setEditedBy(caller.hierarchyId());
        user.setLoginPassword(hash);
        user.setMustChangePassword(true);
        user.setFailedAttempts(0);
        user.setLockTime(null);
        user.setEditedBy(caller.hierarchyId());
        adminUserRepository.save(adminUser);
        userDetailsRepository.save(user);

        audit("EMPLOYEE_PASSWORD_RESET", caller, profile.getEmployeeCode(), requestTime);

        EmployeeNotificationService.Result sent = notificationService.sendTemporaryPassword(profile, temporaryPassword, true);
        List<String> warnings = new ArrayList<>();
        if (!sent.emailRequested()) {
            warnings.add("The email with the new temporary password could not be sent.");
        }
        if (!sent.smsRequested() && sent.smsNote() != null) {
            warnings.add(sent.smsNote());
        }
        return new EmployeeActionResponse(toResponse(profile, user), sent.emailRequested(), sent.smsRequested(),
                sent.smsNote(), warnings);
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public EmployeeResponse updatePermissions(Long id, PermissionOverrideRequest request) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        LocalDateTime requestTime = LocalDateTime.now();
        EmployeeProfile profile = findScoped(id, caller);
        if (request == null) {
            throw EmployeeApiException.badRequest("Request body is required.");
        }

        List<FieldErrorDetailsDTO> errors = new ArrayList<>();
        Set<String> extra = PermissionCodes.parse(request.extraPermissions());
        Set<String> removed = PermissionCodes.parse(request.removedPermissions());
        validatePermissionCodes(extra, "extraPermissions", errors);
        validatePermissionCodes(removed, "removedPermissions", errors);
        if (!errors.isEmpty()) {
            throw new CustomValidationException(errors);
        }

        AdminUser adminUser = adminUserRepository.findById(profile.getAdminUserId())
                .orElseThrow(() -> EmployeeApiException.notFound("Login account of the employee was not found."));
        UserDetails user = userDetailsRepository.findByHierarchyId(profile.getAdminUserId())
                .orElseThrow(() -> EmployeeApiException.notFound("Login details of the employee were not found."));

        profile.setExtraPermissions(PermissionCodes.join(extra));
        profile.setRemovedPermissions(PermissionCodes.join(removed));
        profile.setEditedBy(caller.hierarchyId());
        adminUser.setEditedBy(caller.hierarchyId());
        user.setEditedBy(caller.hierarchyId());
        applyPermissions(profile, adminUser, user);

        adminUserRepository.save(adminUser);
        userDetailsRepository.save(user);
        profile = profileRepository.save(profile);

        audit("EMPLOYEE_PERMISSIONS", caller, profile.getEmployeeCode(), requestTime);
        return toResponse(profile, user);
    }

    // =========================================================================================== shift overrides

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ShiftOverrideResponse addShiftOverride(Long id, ShiftOverrideRequest request) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        LocalDateTime requestTime = LocalDateTime.now();
        EmployeeProfile profile = findScoped(id, caller);
        if (request == null || request.date() == null) {
            throw EmployeeApiException.badRequest("date is required.");
        }

        LocalDate today = today();
        if (request.date().isBefore(today)) {
            throw EmployeeApiException.badRequest("The date cannot be in the past.");
        }
        if (request.date().isAfter(today.plusDays(MAX_OVERRIDE_DAYS_AHEAD))) {
            throw EmployeeApiException.badRequest("The date cannot be more than " + MAX_OVERRIDE_DAYS_AHEAD + " days ahead.");
        }
        if (request.allowedFrom() != null && request.allowedTo() != null
                && request.allowedTo().isBefore(request.allowedFrom())) {
            throw EmployeeApiException.badRequest("\"Allowed to\" must not be before \"allowed from\".");
        }
        if (request.reason() != null && request.reason().length() > 255) {
            throw EmployeeApiException.badRequest("The reason is too long (255 characters at most).");
        }

        EmployeeShiftOverride o = new EmployeeShiftOverride();
        o.setEmployeeId(profile.getId());
        o.setOverrideDate(request.date());
        o.setAllowedFrom(request.allowedFrom());
        o.setAllowedTo(request.allowedTo());
        o.setReason(clean(request.reason()));
        o.setGrantedBy(caller.hierarchyId());
        o = overrideRepository.save(o);

        sessionGuard.invalidate(profile.getAdminUserId());
        audit("EMPLOYEE_SHIFT_OVERRIDE", caller, profile.getEmployeeCode() + " date=" + request.date(), requestTime);
        return toOverrideResponse(o);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ShiftOverrideResponse> listShiftOverrides(Long id) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireAdminOrSuperAdmin();
        EmployeeProfile profile = findScoped(id, caller);
        return overrideRepository.findTop20ByEmployeeIdOrderByOverrideDateDescIdDesc(profile.getId()).stream()
                .map(this::toOverrideResponse)
                .toList();
    }

    // =========================================================================================== helpers

    private EmployeeProfile findScoped(Long id, EmployeeCallerResolver.Caller caller) {
        EmployeeProfile profile = profileRepository.findById(id)
                .orElseThrow(() -> EmployeeApiException.notFound("Employee not found."));
        // another Admin's employee looks the same as a missing one
        if (caller.parentScope() != null && !caller.parentScope().equals(profile.getParentAccount())) {
            throw EmployeeApiException.notFound("Employee not found.");
        }
        return profile;
    }

    private void applyPermissions(EmployeeProfile profile, AdminUser adminUser, UserDetails user) {
        Set<String> effective = PermissionCodes.effective(
                PermissionCodes.parse(profile.getDepartment().getDefaultPermissions()),
                PermissionCodes.parse(profile.getExtraPermissions()),
                PermissionCodes.parse(profile.getRemovedPermissions()));
        String joined = PermissionCodes.join(effective);
        adminUser.setPermission(joined);
        user.setPermission(joined);
    }

    private boolean hasManualChanges(EmployeeProfile profile) {
        return !PermissionCodes.parse(profile.getExtraPermissions()).isEmpty()
                || !PermissionCodes.parse(profile.getRemovedPermissions()).isEmpty();
    }

    private String resolveParentAccount(EmployeeCallerResolver.Caller caller, String requested,
                                        List<FieldErrorDetailsDTO> errors) {
        if (!caller.superAdmin()) {
            return caller.hierarchyId(); // an Admin always creates under their own account
        }
        String parent = clean(requested);
        if (parent == null) {
            errors.add(new FieldErrorDetailsDTO("parentAccount", "Select the Admin this employee belongs to."));
            return null;
        }
        if (!adminRepository.existsById(parent)) {
            errors.add(new FieldErrorDetailsDTO("parentAccount", "Admin " + parent + " was not found."));
            return null;
        }
        return parent;
    }

    private DepartmentMaster resolveDepartment(Long id, List<FieldErrorDetailsDTO> errors) {
        if (id == null) {
            errors.add(new FieldErrorDetailsDTO("departmentId", "Department is required."));
            return null;
        }
        DepartmentMaster department = departmentRepository.findById(id).orElse(null);
        if (department == null) {
            errors.add(new FieldErrorDetailsDTO("departmentId", "Department was not found."));
            return null;
        }
        if (!department.isActive() || !department.getScopes().contains(DepartmentScopeType.EMPLOYEE)) {
            errors.add(new FieldErrorDetailsDTO("departmentId", "This department cannot be used for employees."));
            return null;
        }
        return department;
    }

    private ShiftMaster resolveShift(Long id, List<FieldErrorDetailsDTO> errors) {
        if (id == null) {
            errors.add(new FieldErrorDetailsDTO("shiftId", "Shift is required."));
            return null;
        }
        ShiftMaster shift = shiftRepository.findById(id).orElse(null);
        if (shift == null) {
            errors.add(new FieldErrorDetailsDTO("shiftId", "Shift was not found."));
            return null;
        }
        if (!shift.isActive()) {
            errors.add(new FieldErrorDetailsDTO("shiftId", "This shift is not active."));
            return null;
        }
        return shift;
    }

    private void validateName(String name, List<FieldErrorDetailsDTO> errors) {
        if (name == null || !NAME.matcher(name).matches()) {
            errors.add(new FieldErrorDetailsDTO("name", "Enter the full name (2-100 letters; spaces, dots, apostrophes and hyphens are allowed)."));
        }
    }

    private void validateEmail(String email, List<FieldErrorDetailsDTO> errors) {
        if (email == null || email.length() > 150 || !EMAIL.matcher(email).matches()) {
            errors.add(new FieldErrorDetailsDTO("email", "Enter a valid official email address."));
        }
    }

    private void validateMobile(String mobile, List<FieldErrorDetailsDTO> errors) {
        if (mobile == null || !MOBILE.matcher(mobile).matches()) {
            errors.add(new FieldErrorDetailsDTO("mobileNumber", "Mobile number must be 10 digits."));
        }
    }

    private void validateDesignation(String designation, List<FieldErrorDetailsDTO> errors) {
        if (designation != null && designation.trim().length() > 100) {
            errors.add(new FieldErrorDetailsDTO("designation", "Designation is too long (100 characters at most)."));
        }
    }

    private void validateJoiningDate(LocalDate date, List<FieldErrorDetailsDTO> errors) {
        if (date.isAfter(today().plusDays(90))) {
            errors.add(new FieldErrorDetailsDTO("joiningDate", "Joining date cannot be more than 90 days ahead."));
        }
        if (date.isBefore(LocalDate.of(2000, 1, 1))) {
            errors.add(new FieldErrorDetailsDTO("joiningDate", "Joining date is not valid."));
        }
    }

    private List<String> normalizeWeeklyOff(List<String> requested, List<FieldErrorDetailsDTO> errors) {
        if (requested == null) {
            return List.of(DayOfWeek.SUNDAY.name());
        }
        Set<DayOfWeek> days = EnumSet.noneOf(DayOfWeek.class);
        for (String raw : requested) {
            try {
                days.add(DayOfWeek.valueOf(raw.trim().toUpperCase(Locale.ROOT)));
            } catch (Exception e) {
                errors.add(new FieldErrorDetailsDTO("weeklyOff", "\"" + raw + "\" is not a day of the week."));
            }
        }
        if (days.size() == 7) {
            errors.add(new FieldErrorDetailsDTO("weeklyOff", "Every day cannot be a weekly off."));
        }
        return days.stream().sorted().map(Enum::name).toList();
    }

    private void validatePermissionCodes(Set<String> codes, String field, List<FieldErrorDetailsDTO> errors) {
        List<String> bad = PermissionCodes.invalid(codes);
        if (!bad.isEmpty()) {
            errors.add(new FieldErrorDetailsDTO(field, "Invalid permission code(s): " + String.join(", ", bad)
                    + ". A code is 4 digits, for example 0102."));
            return;
        }
        Set<String> blocked = blockedMenuCodes == null ? Set.of()
                : blockedMenuCodes.stream().map(String::trim).filter(s -> !s.isEmpty()).collect(Collectors.toSet());
        for (String code : codes) {
            if (blocked.contains(PermissionCodes.menuOf(code))) {
                errors.add(new FieldErrorDetailsDTO(field, "Menu " + PermissionCodes.menuOf(code)
                        + " cannot be given to an employee."));
                return;
            }
        }
    }

    private void checkDuplicates(String mobile, String email, List<FieldErrorDetailsDTO> errors) {
        try {
            phoneNumberValidationService.validatePhoneNumber(mobile);
        } catch (IllegalArgumentException e) {
            errors.add(new FieldErrorDetailsDTO("mobileNumber", e.getMessage()));
        }
        if (adminUserRepository.existsByMobileNumber(mobile)
                && errors.stream().noneMatch(e -> "mobileNumber".equals(e.getField()))) {
            errors.add(new FieldErrorDetailsDTO("mobileNumber", "This mobile number is already used."));
        }
        if (adminUserRepository.existsByEmailIdIgnoreCase(email) || userDetailsRepository.findByEmailId(email).isPresent()) {
            errors.add(new FieldErrorDetailsDTO("email", "This email is already used by another user."));
        }
    }

    private EmployeeStatus parseStatus(String status) {
        try {
            return EmployeeStatus.valueOf(status.trim().toUpperCase(Locale.ROOT));
        } catch (Exception e) {
            throw EmployeeApiException.badRequest("status must be ACTIVE, INACTIVE or SUSPENDED.");
        }
    }

    private LocalDate today() {
        return LocalDate.now(ZoneId.of(timezone));
    }

    private static String clean(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String escapeLike(String value) {
        return value.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_");
    }

    private String clientIp() {
        try {
            var attributes = RequestContextHolder.getRequestAttributes();
            if (attributes instanceof ServletRequestAttributes sra) {
                HttpServletRequest request = sra.getRequest();
                String forwarded = request.getHeader("X-Forwarded-For");
                if (forwarded != null && !forwarded.isBlank()) {
                    return forwarded.split(",")[0].trim();
                }
                return request.getRemoteAddr();
            }
        } catch (Exception ignored) {
            // fall through
        }
        return "0.0.0.0";
    }

    private void audit(String action, EmployeeCallerResolver.Caller caller, String detail, LocalDateTime requestTime) {
        try {
            commonFunctions.saveScsLogs(action + " by " + caller.hierarchyId() + ": " + detail, requestTime,
                    clientIp(), "OK", LocalDateTime.now());
        } catch (Exception e) {
            log.error("Could not write the audit log for {}: {}", action, e.getMessage());
        }
    }

    // =========================================================================================== mapping

    private EmployeeResponse toResponse(EmployeeProfile p, UserDetails user) {
        ShiftMaster s = p.getShift();
        DepartmentMaster d = p.getDepartment();
        Set<String> preset = PermissionCodes.parse(d.getDefaultPermissions());
        Set<String> effective = PermissionCodes.effective(preset,
                PermissionCodes.parse(p.getExtraPermissions()), PermissionCodes.parse(p.getRemovedPermissions()));
        List<String> weeklyOff = ShiftRules.parseWeeklyOff(p.getWeeklyOff()).stream().sorted().map(Enum::name).toList();
        return new EmployeeResponse(p.getId(), p.getAdminUserId(), p.getEmployeeCode(), p.getFullName(), p.getEmail(),
                p.getMobileNumber(), d.getId(), d.getCode(), d.getName(), p.getDesignation(), p.getJoiningDate(),
                p.getExitDate(), s.getId(), s.getName(),
                ShiftRules.label(s.getName(), s.isAlwaysOpen(), s.getStartTime(), s.getEndTime()),
                weeklyOff, p.getStatus().name(), p.getParentAccount(), PermissionCodes.join(effective),
                PermissionCodes.join(preset), nullToEmpty(p.getExtraPermissions()), nullToEmpty(p.getRemovedPermissions()),
                user == null ? null : Boolean.TRUE.equals(user.getMustChangePassword()),
                p.getCreatedOn(), p.getCreatedBy(), p.getLastEditedOn(), p.getEditedBy());
    }

    private ShiftOverrideResponse toOverrideResponse(EmployeeShiftOverride o) {
        return new ShiftOverrideResponse(o.getId(), o.getOverrideDate(), o.getAllowedFrom(), o.getAllowedTo(),
                o.getReason(), o.getGrantedBy(), o.getCreatedOn());
    }

    private static String nullToEmpty(String s) {
        return s == null ? "" : s;
    }
}
