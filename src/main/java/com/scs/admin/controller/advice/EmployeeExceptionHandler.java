package com.scs.admin.controller.advice;

import com.scs.admin.controller.DepartmentController;
import com.scs.admin.controller.EmployeeController;
import com.scs.admin.controller.ShiftController;
import com.scs.admin.exception.EmployeeApiException;
import com.scs.admin.response.CommonResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.ExceptionHandler;
import org.springframework.web.bind.annotation.RestControllerAdvice;

/**
 * Turns EmployeeApiException into a response with the right HTTP status. It runs before the global handler,
 * which answers every RuntimeException with 400, and only for the Employee Management controllers.
 */
@RestControllerAdvice(assignableTypes = {EmployeeController.class, DepartmentController.class, ShiftController.class})
@Order(Ordered.HIGHEST_PRECEDENCE)
@Slf4j
public class EmployeeExceptionHandler {

    @ExceptionHandler(EmployeeApiException.class)
    public ResponseEntity<CommonResponse<Object>> handle(EmployeeApiException ex) {
        log.warn("Employee API error {}: {}", ex.getStatus().value(), ex.getMessage());
        return ResponseEntity.status(ex.getStatus())
                .body(CommonResponse.error(ex.getStatus().value(), ex.getMessage()));
    }
}
