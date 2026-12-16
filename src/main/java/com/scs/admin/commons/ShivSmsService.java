package com.scs.admin.commons;

import com.scs.admin.entities.SmsCredentialsMaster;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;


import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.math.BigDecimal;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.LocalDateTime;

import java.time.LocalDateTime;

@Service
public class ShivSmsService {

    @Value("${sms.shiv.base-url}")
    private String baseUrl;

    @Value("${sms.shiv.user}")
    private String user;

    @Value("${sms.shiv.password}")
    private String password;

    @Value("${sms.shiv.sender-id}")
    private String senderId;

    @Value("${sms.shiv.pe-id}")
    private String peId;

    @Value("${sms.shiv.template-id}")
    private String templateId;

    @Value("${sms.shiv.route}")
    private String route;

    @Autowired
    private CommonFunctions commonFunctions;

//    public String sendOtpSms(String mobileNumber, String name, String otp) {
//        try {
//
//            // EXACT TEMPLATE STYLE (like your working URL)
//            String message = "Dear " + name
//                    + ", please enter the given otp to access your account, it will be expire in 2 min. OTP: "
//                    + otp
//                    + " Please do not share your Otp with anyone for security reason. Thank you for choosing SMART CREDIT SOLUTION.";
//
//            String encodedMessage = URLEncoder.encode(message, StandardCharsets.UTF_8);
//
//            String url = baseUrl
//                    + "?user=" + user
//                    + "&password=" + password
//                    + "&senderid=" + senderId
//                    + "&channel=Trans"
//                    + "&DCS=0"
//                    + "&flashsms=0"
//                    + "&number=91" + mobileNumber
//                    + "&text=" + encodedMessage
//                    + "&route=" + route
//                    + "&Peid=" + peId
//                    + "&DLTTemplateId=" + templateId;
//
//            LocalDateTime requestTime = LocalDateTime.now();
//
//            URL obj = new URL(url);
//            HttpURLConnection conn = (HttpURLConnection) obj.openConnection();
//            conn.setRequestMethod("GET");
//            conn.setConnectTimeout(10000);
//            conn.setReadTimeout(10000);
//
//            BufferedReader in = new BufferedReader(
//                    new InputStreamReader(conn.getInputStream())
//            );
//
//            String inputLine;
//            StringBuilder response = new StringBuilder();
//
//            while ((inputLine = in.readLine()) != null) {
//                response.append(inputLine);
//            }
//            in.close();
//
//            String responseStr = response.toString();
//
//            //  LOGGING
//            commonFunctions.saveSmsLogs(
//                    requestTime,
//                    url,
//                    LocalDateTime.now(),
//                    responseStr,
//                    null
//            );
//
//            return responseStr;
//
//        } catch (Exception e) {
//            e.printStackTrace();
//
//            commonFunctions.saveSmsLogs(
//                    LocalDateTime.now(),
//                    "SMS_FAILED",
//                    LocalDateTime.now(),
//                    e.getMessage(),
//                    null
//            );
//
//            return "FAILED";
//        }
//    }

    public String sendOtpSms(SmsCredentialsMaster config, String mobileNumber, String name, String otp,String companyName ) {
        try {

            // 1. Build message dynamically from DB template
//            String companyName = config.getTemplate(); // only company name from DB

            String message = "Dear " + name
                    + ", please enter the given otp to access your account, it will be expire in 2 min. OTP: "
                    + otp
                    + " Please do not share your Otp with anyone for security reason. Thank you for choosing "
                    + companyName;

            String encodedMessage = URLEncoder.encode(message, StandardCharsets.UTF_8);

            // 2. Build URL dynamically
            String url = config.getBaseUrl()
                    + "?user=" + config.getUsername()
                    + "&password=" + config.getPassword()
                    + "&senderid=" + config.getSenderId()
                    + "&channel=Trans"
                    + "&DCS=0"
                    + "&flashsms=0"
                    + "&number=91" + mobileNumber
                    + "&text=" + encodedMessage
                    + "&route=" + config.getRoute()
                    + "&Peid=" + config.getPeId()
                    + "&DLTTemplateId=" + config.getDltTemplateId();

            LocalDateTime requestTime = LocalDateTime.now();

            URL obj = new URL(url);
            HttpURLConnection conn = (HttpURLConnection) obj.openConnection();
            conn.setRequestMethod("GET");

            BufferedReader in = new BufferedReader(
                    new InputStreamReader(conn.getInputStream())
            );

            String inputLine;
            StringBuilder response = new StringBuilder();

            while ((inputLine = in.readLine()) != null) {
                response.append(inputLine);
            }
            in.close();

            String responseStr = response.toString();

            // logging
            commonFunctions.saveSmsLogs(
                    requestTime,
                    url,
                    LocalDateTime.now(),
                    responseStr,
                    null
            );

            return responseStr;

        } catch (Exception e) {
            e.printStackTrace();

            commonFunctions.saveSmsLogs(
                    LocalDateTime.now(),
                    "SMS_FAILED",
                    LocalDateTime.now(),
                    e.getMessage(),
                    null
            );

            return "FAILED";
        }
    }


    /**
     * Sends an already built text through the gateway of the given credentials row, with the given DLT template id.
     * The text must match the registered template. What is written to the SMS log hides the text and the gateway
     * password, because the text can hold a temporary password.
     *
     * @return the gateway answer, or "FAILED"
     */
    public String sendTemplatedSms(SmsCredentialsMaster config, String mobileNumber, String message,
                                   String dltTemplateId, String logLabel) {
        LocalDateTime requestTime = LocalDateTime.now();
        String logged = logLabel + " to " + maskMobile(mobileNumber);
        try {
            String url = config.getBaseUrl()
                    + "?user=" + config.getUsername()
                    + "&password=" + config.getPassword()
                    + "&senderid=" + config.getSenderId()
                    + "&channel=Trans"
                    + "&DCS=0"
                    + "&flashsms=0"
                    + "&number=91" + mobileNumber
                    + "&text=" + URLEncoder.encode(message, StandardCharsets.UTF_8)
                    + "&route=" + config.getRoute()
                    + "&Peid=" + config.getPeId()
                    + "&DLTTemplateId=" + dltTemplateId;

            HttpURLConnection conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10_000);
            conn.setReadTimeout(10_000);

            StringBuilder response = new StringBuilder();
            try (BufferedReader in = new BufferedReader(new InputStreamReader(conn.getInputStream()))) {
                String line;
                while ((line = in.readLine()) != null) {
                    response.append(line);
                }
            }

            commonFunctions.saveSmsLogs(requestTime, logged, LocalDateTime.now(), response.toString(), null);
            return response.toString();

        } catch (Exception e) {
            commonFunctions.saveSmsLogs(requestTime, logged, LocalDateTime.now(), "FAILED: " + e.getMessage(), null);
            return "FAILED";
        }
    }

    private static String maskMobile(String mobileNumber) {
        if (mobileNumber == null || mobileNumber.length() < 4) {
            return "****";
        }
        return "******" + mobileNumber.substring(mobileNumber.length() - 4);
    }

    public String sendFundReversalOtpSms(
            SmsCredentialsMaster config,
            String mobileNumber,
            String otp,
            String walletType,
            String fundType,
            String userName,
            BigDecimal amount
    ) {
        try {

//            String message = otp
//                    + " is OTP for "
//                    + fundType
//                    + " fund reversal by "
//                    + userName
//                    + " amount of Rs. "
//                    + amount
//                    + " exclusive charges (SMART CREDIT SOLUTION )";

            String message = otp
                    + " is OTP for "
                    + walletType
                    + " "
                    + fundType
                    + " fund reversal by "
                    + userName
                    + " amount of Rs. "
                    + amount
                    + " exclusive charges (SMART CREDIT SOLUTION )";

            String encodedMessage =
                    URLEncoder.encode(message, StandardCharsets.UTF_8);

            String url = config.getBaseUrl()
                    + "?user=" + config.getUsername()
                    + "&password=" + config.getPassword()
                    + "&senderid=" + config.getSenderId()
                    + "&channel=Trans"
                    + "&DCS=0"
                    + "&flashsms=0"
                    + "&number=91" + mobileNumber
                    + "&text=" + encodedMessage
                    + "&route=" + config.getRoute()
                    + "&Peid=" + config.getPeId()
                    + "&DLTTemplateId=" + config.getDltTemplateId();

            LocalDateTime requestTime = LocalDateTime.now();

            URL obj = new URL(url);
            HttpURLConnection conn =
                    (HttpURLConnection) obj.openConnection();

            conn.setRequestMethod("GET");

            BufferedReader in = new BufferedReader(
                    new InputStreamReader(conn.getInputStream())
            );

            String inputLine;
            StringBuilder response = new StringBuilder();

            while ((inputLine = in.readLine()) != null) {
                response.append(inputLine);
            }

            in.close();

            String responseStr = response.toString();

            commonFunctions.saveSmsLogs(
                    requestTime,
                    url,
                    LocalDateTime.now(),
                    responseStr,
                    null
            );

            return responseStr;

        } catch (Exception e) {

            e.printStackTrace();

            commonFunctions.saveSmsLogs(
                    LocalDateTime.now(),
                    "FUND_REVERSAL_SMS_FAILED",
                    LocalDateTime.now(),
                    e.getMessage(),
                    null
            );

            return "FAILED";
        }
    }

}
