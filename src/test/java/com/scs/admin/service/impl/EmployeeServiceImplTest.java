package com.scs.admin.service.impl;

import com.scs.admin.commons.CommonFunctions;
import com.scs.admin.dto.employee.EmployeeDtos.*;
import com.scs.admin.entities.*;
import com.scs.admin.exception.CustomValidationException;
import com.scs.admin.exception.EmployeeApiException;
import com.scs.admin.repositories.*;
import com.scs.admin.request.HierarchyRegistrationRequest;
import com.scs.admin.service.HierarchyAccessService;
import com.scs.admin.util.IdGenerator;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.extension.ExtendWith;
import org.mockito.ArgumentCaptor;
import org.mockito.junit.jupiter.MockitoExtension;
import org.mockito.junit.jupiter.MockitoSettings;
import org.mockito.quality.Strictness;
import org.springframework.http.HttpStatus;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.test.util.ReflectionTestUtils;

import java.time.LocalDate;
import java.time.LocalTime;
import java.time.ZoneId;
import java.util.List;
import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.*;

@ExtendWith(MockitoExtension.class)
@MockitoSettings(strictness = Strictness.LENIENT)
class EmployeeServiceImplTest {

    private static final EmployeeCallerResolver.Caller ADMIN_1 = new EmployeeCallerResolver.Caller("SCS-AD-001", false);
    private static final EmployeeCallerResolver.Caller SUPER_ADMIN = new EmployeeCallerResolver.Caller("SCS-SA-001", true);

    private EmployeeProfileRepository profileRepository;
    private EmployeeShiftOverrideRepository overrideRepository;
    private DepartmentMasterRepository departmentRepository;
    private ShiftMasterRepository shiftRepository;
    private AdminUserRepository adminUserRepository;
    private AdminRepository adminRepository;
    private UserDetailsRepository userDetailsRepository;
    private IdGenerator idGenerator;
    private HierarchyAccessService hierarchyAccessService;
    private PhoneNumberValidationService phoneNumberValidationService;
    private PasswordEncoder passwordEncoder;
    private EmployeeNotificationService notificationService;
    private EmployeeSessionGuard sessionGuard;
    private EmployeeCallerResolver callerResolver;
    private CommonFunctions commonFunctions;

    private EmployeeServiceImpl service;
    private DepartmentMaster operations;
    private ShiftMaster morning;

    @BeforeEach
    void setUp() {
        profileRepository = mock(EmployeeProfileRepository.class);
        overrideRepository = mock(EmployeeShiftOverrideRepository.class);
        departmentRepository = mock(DepartmentMasterRepository.class);
        shiftRepository = mock(ShiftMasterRepository.class);
        adminUserRepository = mock(AdminUserRepository.class);
        adminRepository = mock(AdminRepository.class);
        userDetailsRepository = mock(UserDetailsRepository.class);
        idGenerator = mock(IdGenerator.class);
        hierarchyAccessService = mock(HierarchyAccessService.class);
        phoneNumberValidationService = mock(PhoneNumberValidationService.class);
        passwordEncoder = mock(PasswordEncoder.class);
        notificationService = mock(EmployeeNotificationService.class);
        sessionGuard = mock(EmployeeSessionGuard.class);
        callerResolver = mock(EmployeeCallerResolver.class);
        commonFunctions = mock(CommonFunctions.class);

        service = new EmployeeServiceImpl(profileRepository, overrideRepository, departmentRepository, shiftRepository,
                adminUserRepository, adminRepository, userDetailsRepository, idGenerator, hierarchyAccessService,
                phoneNumberValidationService, passwordEncoder, notificationService, sessionGuard, callerResolver,
                commonFunctions);
        ReflectionTestUtils.setField(service, "timezone", "Asia/Kolkata");
        ReflectionTestUtils.setField(service, "blockedMenuCodes", List.of("11"));

        operations = department(1L, "OPS", "Operations", "0101,0102", DepartmentScopeType.EMPLOYEE);
        morning = shift(2L);

        when(callerResolver.requireAdminOrSuperAdmin()).thenReturn(ADMIN_1);
        when(departmentRepository.findById(1L)).thenReturn(Optional.of(operations));
        when(shiftRepository.findById(2L)).thenReturn(Optional.of(morning));
        when(idGenerator.generateHierarchyEntityId("Admin User", "AD")).thenReturn("AD-AU-007");
        when(idGenerator.generateEmployeeCode()).thenReturn("SCS-EMP-00001");
        when(passwordEncoder.encode(anyString())).thenReturn("HASHED");
        when(adminUserRepository.existsByMobileNumber(anyString())).thenReturn(false);
        when(adminUserRepository.existsByEmailIdIgnoreCase(anyString())).thenReturn(false);
        when(userDetailsRepository.findByEmailId(anyString())).thenReturn(Optional.empty());
        when(profileRepository.save(any(EmployeeProfile.class))).thenAnswer(i -> i.getArgument(0));
        when(notificationService.sendTemporaryPassword(any(), anyString(), anyBoolean()))
                .thenReturn(new EmployeeNotificationService.Result(true, false, "SMS is not enabled."));
    }

    // ------------------------------------------------------------------------------------ builders

    private static DepartmentMaster department(Long id, String code, String name, String preset, DepartmentScopeType scope) {
        DepartmentMaster d = new DepartmentMaster();
        d.setId(id);
        d.setCode(code);
        d.setName(name);
        d.setDefaultPermissions(preset);
        d.setActive(true);
        d.getScopes().add(scope);
        return d;
    }

    private static ShiftMaster shift(Long id) {
        ShiftMaster s = new ShiftMaster();
        s.setId(id);
        s.setCode("MORNING");
        s.setName("Morning");
        s.setStartTime(LocalTime.of(9, 0));
        s.setEndTime(LocalTime.of(18, 0));
        s.setActive(true);
        return s;
    }

    private CreateEmployeeRequest request() {
        return new CreateEmployeeRequest("Rajesh Kumar", "Rajesh@QinStarPay.in", "9876543210", 1L, null, 2L,
                "Executive", null, null, null, null);
    }

    private EmployeeProfile existingProfile(String parentAccount, EmployeeStatus status) {
        EmployeeProfile p = new EmployeeProfile();
        p.setId(10L);
        p.setAdminUserId("AD-AU-007");
        p.setParentAccount(parentAccount);
        p.setEmployeeCode("SCS-EMP-00001");
        p.setFullName("Rajesh Kumar");
        p.setEmail("rajesh@qinstarpay.in");
        p.setMobileNumber("9876543210");
        p.setDepartment(operations);
        p.setShift(morning);
        p.setJoiningDate(LocalDate.of(2026, 12, 1));
        p.setStatus(status);
        p.setWeeklyOff("SUNDAY");
        when(profileRepository.findById(10L)).thenReturn(Optional.of(p));
        return p;
    }

    private AdminUser adminUserFor(EmployeeProfile p) {
        AdminUser a = new AdminUser();
        a.setId(p.getAdminUserId());
        a.setParentAccount(p.getParentAccount());
        a.setStatus(true);
        a.setPermission("0101,0102");
        when(adminUserRepository.findById(p.getAdminUserId())).thenReturn(Optional.of(a));
        return a;
    }

    private UserDetails userFor(EmployeeProfile p) {
        UserDetails u = new UserDetails();
        u.setHierarchyId(p.getAdminUserId());
        u.setHierarchyCode("AU");
        u.setUserStatus("Active");
        u.setPermission("0101,0102");
        when(userDetailsRepository.findByHierarchyId(p.getAdminUserId())).thenReturn(Optional.of(u));
        return u;
    }

    private List<String> fieldsOf(CustomValidationException e) {
        return e.getErrors().stream().map(err -> err.getField()).toList();
    }

    // ------------------------------------------------------------------------------------ create

    @Test
    void createMakesTheLoginAccountAndTheProfileFromTheDepartmentPreset() {
        EmployeeActionResponse response = service.create(request());

        ArgumentCaptor<AdminUser> adminCaptor = ArgumentCaptor.forClass(AdminUser.class);
        verify(adminUserRepository).save(adminCaptor.capture());
        AdminUser admin = adminCaptor.getValue();
        assertEquals("AD-AU-007", admin.getId());
        assertEquals("SCS-AD-001", admin.getParentAccount());          // an Admin creates under their own account
        assertEquals("SCS-EMP-00001", admin.getUsername());
        assertEquals("HASHED", admin.getPassword());                   // only the hash is stored
        assertEquals("rajesh@qinstarpay.in", admin.getEmailId());      // e-mail is lower-cased
        assertEquals("0101,0102", admin.getPermission());              // the department preset
        assertEquals("SCS-AD-001", admin.getCreatedBy());

        ArgumentCaptor<UserDetails> userCaptor = ArgumentCaptor.forClass(UserDetails.class);
        verify(userDetailsRepository).save(userCaptor.capture());
        UserDetails user = userCaptor.getValue();
        assertEquals("AU", user.getHierarchyCode());
        assertEquals("HASHED", user.getLoginPassword());
        assertEquals("Active", user.getUserStatus());
        assertTrue(user.getMustChangePassword());                      // must choose their own password at first login
        assertEquals("0101,0102", user.getPermission());

        ArgumentCaptor<EmployeeProfile> profileCaptor = ArgumentCaptor.forClass(EmployeeProfile.class);
        verify(profileRepository).save(profileCaptor.capture());
        EmployeeProfile profile = profileCaptor.getValue();
        assertEquals("SCS-EMP-00001", profile.getEmployeeCode());
        assertEquals("SUNDAY", profile.getWeeklyOff());                // the default weekly off
        assertEquals(EmployeeStatus.ACTIVE, profile.getStatus());
        assertEquals(LocalDate.now(ZoneId.of("Asia/Kolkata")), profile.getJoiningDate());

        ArgumentCaptor<HierarchyRegistrationRequest> node = ArgumentCaptor.forClass(HierarchyRegistrationRequest.class);
        verify(hierarchyAccessService).registerHierarchyNode(node.capture());
        assertEquals("AD-AU-007", node.getValue().getHierarchyId());
        assertEquals("AU", node.getValue().getHierarchyType());
        assertEquals("SCS-AD-001", node.getValue().getParentHierarchyId());

        assertTrue(response.emailRequested());
        assertTrue(response.warnings().contains("SMS is not enabled."));
        assertEquals("Rajesh Kumar", response.employee().name());
    }

    @Test
    void theTemporaryPasswordIsSentToTheEmployeeAndNeverReturnedOrStoredInPlainText() {
        EmployeeActionResponse response = service.create(request());

        ArgumentCaptor<String> plain = ArgumentCaptor.forClass(String.class);
        verify(notificationService).sendTemporaryPassword(any(EmployeeProfile.class), plain.capture(), eq(false));
        assertEquals(12, plain.getValue().length());
        assertNotEquals("HASHED", plain.getValue());
        verify(passwordEncoder).encode(plain.getValue());
        assertFalse(response.toString().contains(plain.getValue()));
    }

    @Test
    void extraAndRemovedMenusAreAppliedOnTopOfThePreset() {
        CreateEmployeeRequest r = new CreateEmployeeRequest("Rajesh Kumar", "rajesh@qinstarpay.in", "9876543210", 1L,
                LocalDate.now(), 2L, null, List.of("SATURDAY", "SUNDAY"), List.of("0201"), List.of("0102"), null);

        service.create(r);

        ArgumentCaptor<AdminUser> admin = ArgumentCaptor.forClass(AdminUser.class);
        verify(adminUserRepository).save(admin.capture());
        assertEquals("0101,0201", admin.getValue().getPermission());

        ArgumentCaptor<EmployeeProfile> profile = ArgumentCaptor.forClass(EmployeeProfile.class);
        verify(profileRepository).save(profile.capture());
        assertEquals("SATURDAY,SUNDAY", profile.getValue().getWeeklyOff());
        assertEquals("0201", profile.getValue().getExtraPermissions());
        assertEquals("0102", profile.getValue().getRemovedPermissions());
    }

    @Test
    void aMenuThatCanNeverBeDelegatedIsRefusedAndNothingIsSaved() {
        CreateEmployeeRequest r = new CreateEmployeeRequest("Rajesh Kumar", "rajesh@qinstarpay.in", "9876543210", 1L,
                null, 2L, null, null, List.of("1101"), null, null);

        CustomValidationException e = assertThrows(CustomValidationException.class, () -> service.create(r));

        assertTrue(fieldsOf(e).contains("extraPermissions"));
        verify(adminUserRepository, never()).save(any());
        verify(userDetailsRepository, never()).save(any());
        verify(profileRepository, never()).save(any());
    }

    @Test
    void badInputGivesOneErrorPerField() {
        CreateEmployeeRequest r = new CreateEmployeeRequest("R", "not-an-email", "12345", null, null, null, null,
                List.of("FUNDAY"), List.of("12"), null, null);

        CustomValidationException e = assertThrows(CustomValidationException.class, () -> service.create(r));

        List<String> fields = fieldsOf(e);
        assertTrue(fields.containsAll(List.of("name", "email", "mobileNumber", "departmentId", "shiftId", "weeklyOff", "extraPermissions")),
                fields.toString());
    }

    @Test
    void aMobileNumberThatIsAlreadyUsedAnywhereIsRefused() {
        doThrow(new IllegalArgumentException("Phone number already exists in Retailer."))
                .when(phoneNumberValidationService).validatePhoneNumber("9876543210");

        CustomValidationException e = assertThrows(CustomValidationException.class, () -> service.create(request()));

        assertEquals(List.of("mobileNumber"), fieldsOf(e));
        verify(adminUserRepository, never()).save(any());
    }

    @Test
    void anEmailThatIsAlreadyUsedIsRefused() {
        when(adminUserRepository.existsByEmailIdIgnoreCase("rajesh@qinstarpay.in")).thenReturn(true);

        CustomValidationException e = assertThrows(CustomValidationException.class, () -> service.create(request()));

        assertEquals(List.of("email"), fieldsOf(e));
    }

    @Test
    void aDepartmentWithoutTheEmployeeTagCannotBeUsed() {
        DepartmentMaster risk = department(3L, "RISK", "Risk", "0401", DepartmentScopeType.CHARGEBACK);
        when(departmentRepository.findById(3L)).thenReturn(Optional.of(risk));
        CreateEmployeeRequest r = new CreateEmployeeRequest("Rajesh Kumar", "rajesh@qinstarpay.in", "9876543210", 3L,
                null, 2L, null, null, null, null, null);

        CustomValidationException e = assertThrows(CustomValidationException.class, () -> service.create(r));

        assertEquals(List.of("departmentId"), fieldsOf(e));
    }

    @Test
    void theSuperAdminMustChooseWhichAdminTheEmployeeBelongsTo() {
        when(callerResolver.requireAdminOrSuperAdmin()).thenReturn(SUPER_ADMIN);

        CustomValidationException e = assertThrows(CustomValidationException.class, () -> service.create(request()));
        assertEquals(List.of("parentAccount"), fieldsOf(e));

        when(adminRepository.existsById("SCS-AD-002")).thenReturn(true);
        CreateEmployeeRequest withParent = new CreateEmployeeRequest("Rajesh Kumar", "rajesh@qinstarpay.in", "9876543210",
                1L, null, 2L, null, null, null, null, "SCS-AD-002");
        service.create(withParent);

        ArgumentCaptor<AdminUser> admin = ArgumentCaptor.forClass(AdminUser.class);
        verify(adminUserRepository).save(admin.capture());
        assertEquals("SCS-AD-002", admin.getValue().getParentAccount());
        assertEquals("SCS-SA-001", admin.getValue().getCreatedBy());
    }

    @Test
    void anAdminCannotCreateUnderAnotherAdminEvenIfTheyAskTo() {
        CreateEmployeeRequest r = new CreateEmployeeRequest("Rajesh Kumar", "rajesh@qinstarpay.in", "9876543210", 1L,
                null, 2L, null, null, null, null, "SCS-AD-002");

        service.create(r);

        ArgumentCaptor<AdminUser> admin = ArgumentCaptor.forClass(AdminUser.class);
        verify(adminUserRepository).save(admin.capture());
        assertEquals("SCS-AD-001", admin.getValue().getParentAccount());
    }

    @Test
    void aCallerWhoIsNotAdminOrSuperAdminCreatesNothing() {
        when(callerResolver.requireAdminOrSuperAdmin()).thenThrow(EmployeeApiException.forbidden("no"));

        assertThrows(EmployeeApiException.class, () -> service.create(request()));

        verifyNoInteractions(adminUserRepository, userDetailsRepository, profileRepository);
    }

    // ------------------------------------------------------------------------------------ scope

    @Test
    void anAdminCannotSeeAnotherAdminsEmployeeItLooksLikeItDoesNotExist() {
        existingProfile("SCS-AD-002", EmployeeStatus.ACTIVE);

        EmployeeApiException e = assertThrows(EmployeeApiException.class, () -> service.get(10L));

        assertEquals(HttpStatus.NOT_FOUND, e.getStatus());
    }

    @Test
    void theSuperAdminSeesAnyEmployee() {
        when(callerResolver.requireAdminOrSuperAdmin()).thenReturn(SUPER_ADMIN);
        EmployeeProfile p = existingProfile("SCS-AD-002", EmployeeStatus.ACTIVE);
        userFor(p);

        assertEquals("SCS-EMP-00001", service.get(10L).employeeCode());
    }

    // ------------------------------------------------------------------------------------ status

    @Test
    void deactivatingBlocksLoginAndEndsTheRunningSession() {
        EmployeeProfile p = existingProfile("SCS-AD-001", EmployeeStatus.ACTIVE);
        AdminUser admin = adminUserFor(p);
        UserDetails user = userFor(p);
        user.setUserLoginStatus(true);

        EmployeeResponse response = service.changeStatus(10L, new StatusChangeRequest("INACTIVE", null, "left the company"));

        assertEquals("INACTIVE", response.status());
        assertEquals("Inactive", user.getUserStatus());
        assertFalse(user.getUserLoginStatus());
        assertFalse(admin.getStatus());
        assertEquals(LocalDate.now(ZoneId.of("Asia/Kolkata")), p.getExitDate());
        verify(sessionGuard).invalidate("AD-AU-007");
    }

    @Test
    void reactivatingUnlocksTheAccountAndClearsTheExitDate() {
        EmployeeProfile p = existingProfile("SCS-AD-001", EmployeeStatus.INACTIVE);
        p.setExitDate(LocalDate.of(2026, 12, 5));
        AdminUser admin = adminUserFor(p);
        admin.setStatus(false);
        UserDetails user = userFor(p);
        user.setUserStatus("Inactive");
        user.setFailedAttempts(5);
        user.setIsBlocked(true);

        service.changeStatus(10L, new StatusChangeRequest("ACTIVE", null, null));

        assertEquals("Active", user.getUserStatus());
        assertEquals(0, user.getFailedAttempts());
        assertFalse(user.getIsBlocked());
        assertTrue(admin.getStatus());
        assertNull(p.getExitDate());
    }

    @Test
    void anUnknownStatusIsRefused() {
        existingProfile("SCS-AD-001", EmployeeStatus.ACTIVE);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(EmployeeApiException.class,
                () -> service.changeStatus(10L, new StatusChangeRequest("GONE", null, null))).getStatus());
    }

    // ------------------------------------------------------------------------------------ password

    @Test
    void resetPasswordGivesANewTemporaryPasswordAndForcesAChange() {
        EmployeeProfile p = existingProfile("SCS-AD-001", EmployeeStatus.ACTIVE);
        AdminUser admin = adminUserFor(p);
        UserDetails user = userFor(p);
        user.setMustChangePassword(false);
        user.setFailedAttempts(4);
        when(passwordEncoder.encode(anyString())).thenReturn("NEW-HASH");

        EmployeeActionResponse response = service.resetPassword(10L);

        assertEquals("NEW-HASH", user.getLoginPassword());
        assertEquals("NEW-HASH", admin.getPassword());
        assertTrue(user.getMustChangePassword());
        assertEquals(0, user.getFailedAttempts());
        verify(notificationService).sendTemporaryPassword(eq(p), anyString(), eq(true));
        assertTrue(response.emailRequested());
    }

    @Test
    void aPasswordCannotBeResetForAnEmployeeWhoIsNotActive() {
        existingProfile("SCS-AD-001", EmployeeStatus.INACTIVE);
        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(EmployeeApiException.class, () -> service.resetPassword(10L)).getStatus());
        verifyNoInteractions(notificationService);
    }

    // ------------------------------------------------------------------------------------ permissions

    @Test
    void permissionChangesAreStoredAsExtraAndRemovedAndTheAccountIsUpdated() {
        EmployeeProfile p = existingProfile("SCS-AD-001", EmployeeStatus.ACTIVE);
        AdminUser admin = adminUserFor(p);
        UserDetails user = userFor(p);

        EmployeeResponse response = service.updatePermissions(10L, new PermissionOverrideRequest(List.of("0305"), List.of("0101")));

        assertEquals("0102,0305", admin.getPermission());
        assertEquals("0102,0305", user.getPermission());
        assertEquals("0102,0305", response.permissions());
        assertEquals("0101,0102", response.presetPermissions());
        assertEquals("0305", response.extraPermissions());
        assertEquals("0101", response.removedPermissions());
    }

    @Test
    void changingTheDepartmentAppliesThePresetAndKeepsTheManualChanges() {
        EmployeeProfile p = existingProfile("SCS-AD-001", EmployeeStatus.ACTIVE);
        p.setExtraPermissions("0305");
        AdminUser admin = adminUserFor(p);
        UserDetails user = userFor(p);
        DepartmentMaster accounts = department(4L, "ACCOUNTS", "Accounts", "0201,0202", DepartmentScopeType.EMPLOYEE);
        when(departmentRepository.findById(4L)).thenReturn(Optional.of(accounts));

        EmployeeActionResponse response = service.update(10L,
                new UpdateEmployeeRequest(null, null, 4L, null, null, null, null));

        assertEquals("0201,0202,0305", admin.getPermission());
        assertEquals("0201,0202,0305", user.getPermission());
        assertEquals("ACCOUNTS", response.employee().departmentCode());
        assertTrue(response.warnings().get(0).contains("manual permission changes were kept"));
        verify(sessionGuard).invalidate("AD-AU-007");
    }

    // ------------------------------------------------------------------------------------ shift override

    @Test
    void aShiftOverrideForADayInThePastIsRefused() {
        existingProfile("SCS-AD-001", EmployeeStatus.ACTIVE);
        LocalDate yesterday = LocalDate.now(ZoneId.of("Asia/Kolkata")).minusDays(1);

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(EmployeeApiException.class,
                () -> service.addShiftOverride(10L, new ShiftOverrideRequest(yesterday, null, null, "x"))).getStatus());
        verify(overrideRepository, never()).save(any());
    }

    @Test
    void aShiftOverrideEndingBeforeItStartsIsRefused() {
        existingProfile("SCS-AD-001", EmployeeStatus.ACTIVE);
        LocalDate today = LocalDate.now(ZoneId.of("Asia/Kolkata"));

        assertEquals(HttpStatus.BAD_REQUEST, assertThrows(EmployeeApiException.class,
                () -> service.addShiftOverride(10L, new ShiftOverrideRequest(today, LocalTime.of(20, 0), LocalTime.of(19, 0), null))).getStatus());
    }

    @Test
    void aValidShiftOverrideIsSavedAndTheSessionCacheIsCleared() {
        existingProfile("SCS-AD-001", EmployeeStatus.ACTIVE);
        LocalDate tomorrow = LocalDate.now(ZoneId.of("Asia/Kolkata")).plusDays(1);
        when(overrideRepository.save(any(EmployeeShiftOverride.class))).thenAnswer(i -> i.getArgument(0));

        ShiftOverrideResponse response = service.addShiftOverride(10L,
                new ShiftOverrideRequest(tomorrow, LocalTime.of(19, 0), LocalTime.of(22, 0), "month end"));

        assertEquals(tomorrow, response.date());
        assertEquals("SCS-AD-001", response.grantedBy());
        verify(sessionGuard).invalidate("AD-AU-007");
    }
}
