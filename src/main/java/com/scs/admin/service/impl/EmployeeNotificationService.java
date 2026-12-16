package com.scs.admin.service.impl;

import com.scs.admin.commons.ShivSmsService;
import com.scs.admin.entities.EmailCredentialsMaster;
import com.scs.admin.entities.EmployeeProfile;
import com.scs.admin.entities.SmsCredentialsMaster;
import com.scs.admin.repositories.EmailCredentialsRepository;
import com.scs.admin.repositories.SmsCredentialsRepository;
import com.scs.admin.service.EmailService;
import com.scs.admin.util.ShiftRules;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.util.Optional;

/**
 * Sends a new or reset employee their temporary password by email and by SMS.
 *
 * Email uses the Email Credentials of the employee's Admin (falling back to the default SCS-AD-001 row), like
 * onboarding does. SMS needs a DLT-approved template, so it stays off until employee.sms.enabled=true and the
 * template id and text are set; until then only the email goes out and the reply says the SMS was skipped.
 * Failures are never thrown: the employee already exists and the admin can use "Reset password" to try again.
 */
@Service
@Slf4j
public class EmployeeNotificationService {

    public record Result(boolean emailRequested, boolean smsRequested, String smsNote) {
    }

    static final String DEFAULT_SENDER_ID = "SCS-AD-001";

    private final EmailService emailService;
    private final EmailCredentialsRepository emailCredentialsRepository;
    private final SmsCredentialsRepository smsCredentialsRepository;
    private final ShivSmsService smsService;

    @Value("${app.admin.login-url:https://admin1.utsabpay.com/enterprise-portal/login}")
    private String portalLoginUrl;

    @Value("${employee.sms.enabled:false}")
    private boolean smsEnabled;

    @Value("${employee.sms.dlt-template-id:}")
    private String smsDltTemplateId;

    /** Must be exactly the registered DLT text. Placeholders: {name} {userId} {password} {portal}. */
    @Value("${employee.sms.template:}")
    private String smsTemplate;

    @Autowired
    public EmployeeNotificationService(EmailService emailService,
                                       EmailCredentialsRepository emailCredentialsRepository,
                                       SmsCredentialsRepository smsCredentialsRepository,
                                       ShivSmsService smsService) {
        this.emailService = emailService;
        this.emailCredentialsRepository = emailCredentialsRepository;
        this.smsCredentialsRepository = smsCredentialsRepository;
        this.smsService = smsService;
    }

    public Result sendTemporaryPassword(EmployeeProfile profile, String temporaryPassword, boolean isReset) {
        boolean emailRequested = sendEmail(profile, temporaryPassword, isReset);
        String[] sms = sendSms(profile, temporaryPassword);
        return new Result(emailRequested, "true".equals(sms[0]), sms[1]);
    }

    // ------------------------------------------------------------------------------------ email

    private boolean sendEmail(EmployeeProfile profile, String temporaryPassword, boolean isReset) {
        try {
            Optional<EmailCredentialsMaster> credentials = emailCredentialsRepository
                    .findByWhitelabelId(profile.getParentAccount())
                    .or(() -> emailCredentialsRepository.findByWhitelabelId(DEFAULT_SENDER_ID));
            if (credentials.isEmpty()) {
                log.warn("Employee {}: no email credentials found, the email was not sent", profile.getEmployeeCode());
                return false;
            }
            EmailCredentialsMaster c = credentials.get();
            emailService.sendSimpleEmail(c, c.getEmail(), c.getPassword(), profile.getEmail(),
                    isReset ? "Your Smart Credit Solution password was reset"
                            : "Welcome to Smart Credit Solution – Your Login Details",
                    buildEmailBody(profile, temporaryPassword, isReset));
            return true;
        } catch (Exception e) {
            log.error("Employee {}: email could not be handed over: {}", profile.getEmployeeCode(), e.getMessage());
            return false;
        }
    }

    String buildEmailBody(EmployeeProfile profile, String temporaryPassword, boolean isReset) {
        String intro = isReset
                ? "Your password was reset by your administrator."
                : "Your employee account has been created on the Smart Credit Solution admin portal.";
        String shift = profile.getShift() == null ? "" : "\nYour shift: " + ShiftRules.label(
                profile.getShift().getName(), profile.getShift().isAlwaysOpen(),
                profile.getShift().getStartTime(), profile.getShift().getEndTime())
                + "\nYou can only log in during your shift.\n";
        return "Dear " + profile.getFullName() + ",\n\n"
                + intro + "\n\n"
                + "Portal Link: " + portalLoginUrl + "\n"
                + "Employee ID: " + profile.getEmployeeCode() + "\n"
                + "Login with your mobile number or this email address.\n"
                + "Temporary password: " + temporaryPassword + "\n"
                + shift
                + "\nYou will be asked to choose a new password the first time you log in. "
                + "Please do not share this password with anyone.\n\n"
                + "Best Regards,\nSmart Credit Solution Team";
    }

    // ------------------------------------------------------------------------------------ SMS

    /** [0] = "true" when handed to the SMS gateway, [1] = note when it was skipped or failed. */
    private String[] sendSms(EmployeeProfile profile, String temporaryPassword) {
        if (!smsEnabled) {
            return new String[]{"false", "SMS is not enabled (employee.sms.enabled=false); only the email was sent."};
        }
        if (smsDltTemplateId == null || smsDltTemplateId.isBlank() || smsTemplate == null || smsTemplate.isBlank()) {
            return new String[]{"false", "SMS template is not configured (employee.sms.dlt-template-id / employee.sms.template)."};
        }
        try {
            Optional<SmsCredentialsMaster> credentials = smsCredentialsRepository
                    .findByWhitelabelId(profile.getParentAccount())
                    .or(() -> smsCredentialsRepository.findByWhitelabelId(DEFAULT_SENDER_ID));
            if (credentials.isEmpty()) {
                return new String[]{"false", "No SMS credentials found."};
            }
            String message = smsTemplate
                    .replace("{name}", profile.getFullName())
                    .replace("{userId}", profile.getEmployeeCode())
                    .replace("{password}", temporaryPassword)
                    .replace("{portal}", portalLoginUrl);
            String answer = smsService.sendTemplatedSms(credentials.get(), profile.getMobileNumber(), message,
                    smsDltTemplateId, "Employee temporary password SMS");
            if ("FAILED".equals(answer)) {
                return new String[]{"false", "The SMS gateway did not accept the message (see SMS logs)."};
            }
            return new String[]{"true", null};
        } catch (Exception e) {
            log.error("Employee {}: SMS could not be sent: {}", profile.getEmployeeCode(), e.getMessage());
            return new String[]{"false", "The SMS could not be sent (see application log)."};
        }
    }
}
