package com.scs.admin.controller;

import com.scs.admin.dto.employee.EmployeeDtos.ShiftRequest;
import com.scs.admin.dto.employee.EmployeeDtos.ShiftResponse;
import com.scs.admin.response.CommonResponse;
import com.scs.admin.service.ShiftService;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;

import java.util.List;

/** Shifts. Anyone signed in can read the active shifts; creating and changing them is SuperAdmin only. */
@RestController
@RequestMapping("/api/shifts")
@RequiredArgsConstructor
public class ShiftController {

    private final ShiftService shiftService;

    @GetMapping
    public ResponseEntity<CommonResponse<List<ShiftResponse>>> list(
            @RequestParam(defaultValue = "false") boolean includeInactive) {
        return ResponseEntity.ok(CommonResponse.success(shiftService.list(includeInactive), "Shifts fetched successfully"));
    }

    @PostMapping
    public ResponseEntity<CommonResponse<ShiftResponse>> create(@RequestBody ShiftRequest request) {
        return ResponseEntity.status(HttpStatus.CREATED)
                .body(CommonResponse.created(shiftService.create(request), "Shift created successfully"));
    }

    @PutMapping("/{id}")
    public ResponseEntity<CommonResponse<ShiftResponse>> update(@PathVariable Long id, @RequestBody ShiftRequest request) {
        return ResponseEntity.ok(CommonResponse.success(shiftService.update(id, request), "Shift updated successfully"));
    }
}
