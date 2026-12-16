package com.scs.admin.service.impl;

import com.scs.admin.dto.FieldErrorDetailsDTO;
import com.scs.admin.dto.employee.EmployeeDtos.ShiftRequest;
import com.scs.admin.dto.employee.EmployeeDtos.ShiftResponse;
import com.scs.admin.entities.ShiftMaster;
import com.scs.admin.exception.CustomValidationException;
import com.scs.admin.exception.EmployeeApiException;
import com.scs.admin.repositories.ShiftMasterRepository;
import com.scs.admin.service.ShiftService;
import com.scs.admin.util.ShiftRules;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

@Service
public class ShiftServiceImpl implements ShiftService {

    private static final Pattern CODE = Pattern.compile("^[A-Z][A-Z0-9_]{1,19}$");

    private final ShiftMasterRepository shiftRepository;
    private final EmployeeCallerResolver callerResolver;

    @Autowired
    public ShiftServiceImpl(ShiftMasterRepository shiftRepository, EmployeeCallerResolver callerResolver) {
        this.shiftRepository = shiftRepository;
        this.callerResolver = callerResolver;
    }

    @Override
    @Transactional(readOnly = true)
    public List<ShiftResponse> list(boolean includeInactive) {
        if (includeInactive) {
            callerResolver.requireSuperAdmin();
        }
        List<ShiftMaster> shifts = includeInactive
                ? shiftRepository.findAllByOrderByNameAsc()
                : shiftRepository.findByActiveTrueOrderByNameAsc();
        return shifts.stream().map(this::toResponse).toList();
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ShiftResponse create(ShiftRequest request) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireSuperAdmin();
        if (request == null) {
            throw EmployeeApiException.badRequest("Request body is required.");
        }

        List<FieldErrorDetailsDTO> errors = new ArrayList<>();
        String code = request.code() == null ? null : request.code().trim().toUpperCase(Locale.ROOT);
        if (code == null || !CODE.matcher(code).matches()) {
            errors.add(new FieldErrorDetailsDTO("code", "Code must be 2-20 characters: capital letters, digits or underscore, starting with a letter."));
        } else if (shiftRepository.existsByCode(code)) {
            errors.add(new FieldErrorDetailsDTO("code", "This code is already used."));
        }
        validateCommon(request, errors);
        if (!errors.isEmpty()) {
            throw new CustomValidationException(errors);
        }

        ShiftMaster s = new ShiftMaster();
        s.setCode(code);
        apply(s, request);
        s.setCreatedBy(caller.hierarchyId());
        return toResponse(shiftRepository.save(s));
    }

    @Override
    @Transactional(rollbackFor = Exception.class)
    public ShiftResponse update(Long id, ShiftRequest request) {
        EmployeeCallerResolver.Caller caller = callerResolver.requireSuperAdmin();
        if (request == null) {
            throw EmployeeApiException.badRequest("Request body is required.");
        }
        ShiftMaster s = shiftRepository.findById(id)
                .orElseThrow(() -> EmployeeApiException.notFound("Shift not found."));

        List<FieldErrorDetailsDTO> errors = new ArrayList<>();
        if (request.code() != null && !request.code().trim().equalsIgnoreCase(s.getCode())) {
            errors.add(new FieldErrorDetailsDTO("code", "The code cannot be changed."));
        }
        validateCommon(request, errors);
        if (!errors.isEmpty()) {
            throw new CustomValidationException(errors);
        }

        apply(s, request);
        if (request.active() != null) {
            s.setActive(request.active());
        }
        s.setEditedBy(caller.hierarchyId());
        return toResponse(shiftRepository.save(s));
    }

    private void validateCommon(ShiftRequest request, List<FieldErrorDetailsDTO> errors) {
        if (request.name() == null || request.name().trim().length() < 2 || request.name().trim().length() > 100) {
            errors.add(new FieldErrorDetailsDTO("name", "Name must be 2-100 characters."));
        }
        if (!Boolean.TRUE.equals(request.alwaysOpen())) {
            if (request.startTime() == null || request.endTime() == null) {
                errors.add(new FieldErrorDetailsDTO("startTime", "Start and end time are required (or choose 24x7)."));
            } else if (request.startTime().equals(request.endTime())) {
                errors.add(new FieldErrorDetailsDTO("endTime", "End time must be different from the start time."));
            }
        }
    }

    private void apply(ShiftMaster s, ShiftRequest request) {
        s.setName(request.name().trim());
        boolean alwaysOpen = Boolean.TRUE.equals(request.alwaysOpen());
        s.setAlwaysOpen(alwaysOpen);
        s.setStartTime(alwaysOpen ? null : request.startTime());
        s.setEndTime(alwaysOpen ? null : request.endTime());
        if (request.active() != null) {
            s.setActive(request.active());
        }
    }

    private ShiftResponse toResponse(ShiftMaster s) {
        return new ShiftResponse(s.getId(), s.getCode(), s.getName(), s.getStartTime(), s.getEndTime(),
                s.isAlwaysOpen(), s.isActive(),
                ShiftRules.label(s.getName(), s.isAlwaysOpen(), s.getStartTime(), s.getEndTime()));
    }
}
