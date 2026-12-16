package com.scs.admin.config;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.scs.admin.response.CommonResponse;
import com.scs.admin.service.impl.EmployeeSessionGuard;
import com.scs.admin.util.AESEncryptionUtil;
import com.scs.admin.util.TokenPayload;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import lombok.extern.slf4j.Slf4j;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import org.springframework.web.filter.OncePerRequestFilter;

import javax.crypto.spec.IvParameterSpec;
import java.io.IOException;
import java.io.PrintWriter;
import java.util.Base64;
import java.util.Map;
import java.util.Set;

@Component
@Slf4j
public class AESFilter extends OncePerRequestFilter {

	private static final Set<String> PATHS_VIEWABLE_WITHOUT_AUTHENTICATION = Set.of("/images/","/webjars/**", "cache",
			"/api/aes/generate-token", "/auth/login", "/auth/verify-otp", "/auth/resend-otp", "/auth/set-password","/auth/forgot-password",
			"/auth/verify-forgot-mpin-otp",  "/api/tenant/config",
			"/api/aes/validate-token", "/api/pg/generate-token", "/auth/forget-verify-otp", "/api/payout/callback", "/api/payout/callback/runpaisa",
			"/api/pg/callback/runpaisa", "/api/pg/callback/nixasoft", "/api/pg/callback/slpe", "/api/pg/callback/unisus",
			"/api/pg/callback/razorpay", "/api/aes/encrypt-credentials", "/api/aes/decrypt-credentials", "/api/pg/callback/cashfree",
			"/v3/api-docs", "/v3/api-docs/**", "/swagger-ui", "/swagger-ui/**", "/swagger-ui.html",
			"/swagger-ui/index.html", "/swagger-ui/swagger-ui.css", "/swagger-ui/swagger-ui-bundle.js",
			"/swagger-ui/swagger-ui-standalone-preset.js", "/enterprises/images/**", "/api/payout/callback/vimopay", "/api/payout/callback/scs",
			"/api/vidual-pay/authorize",  "/api/pg/callback/scs", "/api/hierarchies/view",  "/api/hierarchies/tree",  "/api/hierarchies/data");

	@Value("${app.security.base-secret}")
	private String baseSecret;

	/**
	 * Tokens issued before the hierarchy id was put inside them are still accepted while this is true, so nobody is
	 * logged out during the deploy. Set app.security.allow-legacy-token=false once all old tokens have expired
	 * (tokens last 1 hour) to close the gap completely.
	 */
	@Value("${app.security.allow-legacy-token:true}")
	private boolean allowLegacyToken;

	@Autowired
	private EmployeeSessionGuard employeeSessionGuard;

	@Value("${app.security.pbkdf2-iterations}")
	private int iterations;

	@Value("${app.security.pbkdf2-keylength}")
	private int keyLength;

	@Autowired
	private AESEncryptionUtil aesEncryptionUtil;

	protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain filterChain)
			throws ServletException, IOException {

		String path = request.getRequestURI();
		System.out.println("Path: " + path);
		if (path.contains("/ws")) {
			filterChain.doFilter(request, response);
			return;
		}
		log.info("Request URI: {}", path);
		if (this.isPathViewableWithoutAuthentication(request)) {
			log.info("User is authorized to access this resource without authentication");
			filterChain.doFilter(request, response);
		} else {
			String token = request.getHeader("Authorization");
			if (StringUtils.hasText(token) && token.startsWith("Bearer ")) {
				token = token.substring(7);

				try {
					log.info("Decrypting token...");
					String decryptedCreds = this.decryptToken(token);
					TokenPayload.Parsed payload = TokenPayload.parse(decryptedCreds);
					if (this.isTokenExpired(String.valueOf(payload.issuedAt()), String.valueOf(payload.expiresAt()))) {
						log.error("Unauthorized access - Token expired");
						this.sendErrorResponse(response, 401, "Token is expired.");
						return;
					}

					// The plain-text prefix of the token (hierarchyId|...) is what the controllers trust to know
					// who is calling, so it has to be the one the server put inside the encrypted part.
					String headerHierarchyId = token.split("\\|", 4)[0];
					if (payload.isLegacy()) {
						if (!allowLegacyToken) {
							log.warn("Unauthorized access - legacy token without a bound hierarchy id");
							this.sendErrorResponse(response, 401, "Session is outdated. Please log in again.");
							return;
						}
					} else if (!payload.hierarchyId().equals(headerHierarchyId)) {
						log.warn("Unauthorized access - token prefix does not match the token content");
						this.sendErrorResponse(response, 401, "Invalid token.");
						return;
					}

					request.setAttribute(TokenPayload.BOUND_REQUEST_ATTRIBUTE, !payload.isLegacy());

					// An employee whose shift has ended, or who was deactivated, is logged out within a minute.
					String sessionDenial = employeeSessionGuard.denialReason(headerHierarchyId);
					if (sessionDenial != null) {
						log.warn("Employee session refused for {}: {}", headerHierarchyId, sessionDenial);
						this.sendErrorResponse(response, 401, sessionDenial);
						return;
					}

					log.info("User is authorized to access this resource with authentication");
					filterChain.doFilter(request, response);
				} catch (Exception e) {
					log.error("Error processing token: {}", e.getMessage());
					this.throwException(response);
				}

			} else {
				log.warn("Request is not in whitelist and no token provided.");
				this.throwException(response);
			}
		}
	}

	private boolean isPathViewableWithoutAuthentication(HttpServletRequest request) {
		String contextPath = request.getContextPath();  // e.g., /enterprises
		log.info("<-------- context Path ------> {}", contextPath);

		String requestURI = request.getRequestURI();
		log.info("<-------- request URI ------> {}", requestURI);  // e.g., /enterprises/api/pg/payment/callback

		String path = requestURI.substring(contextPath.length());  // → /api/pg/payment/callback
		log.info("<-------- Path ------> {}", path);

		return PATHS_VIEWABLE_WITHOUT_AUTHENTICATION.stream()
				.anyMatch(path::startsWith);

	}

	private String decryptToken(String token) throws Exception {
		if (token == null || token.isBlank()) {
			throw new IllegalArgumentException("Missing token");
		}

		log.info("Decrypting token: {}", token);

		// hierarchyCode|saltBase64|ivBase64|encryptedToken
		String[] parts = token.split("\\|", 4);
		if (parts.length != 4) {
			throw new IllegalArgumentException("Invalid token format. Expected hierarchy|salt|iv|encryptedToken");
		}

		String hierarchyCode = parts[0];
		String saltBase64 = parts[1];
		byte[] saltBytes = Base64.getDecoder().decode(saltBase64);

		String ivBase64 = parts[2];
		String encryptedToken = parts[3];

		log.info("Generating encryption key using hierarchy type: {}", hierarchyCode);

		// derive the same key from saltBase64
		byte[] derivedKey = aesEncryptionUtil.deriveKey(baseSecret, saltBytes, iterations, keyLength);

		IvParameterSpec ivSpec = new IvParameterSpec(Base64.getDecoder().decode(ivBase64));

		// decrypt payload
        return aesEncryptionUtil.decrypt(encryptedToken, derivedKey, ivSpec);
	}


	private boolean isTokenExpired(String generationTimestamp, String expirationTimestamp) {
		try {
			long expirationTime = Long.parseLong(expirationTimestamp);
			long currentTime = System.currentTimeMillis();

			log.info("Token Generation Time: {}", generationTimestamp);
			log.info("Token Expiration Time: {}", expirationTimestamp);
			log.info("Current System Time: {}", currentTime);

			if (currentTime > expirationTime) {
				log.warn("Token is expired.");
				return true;
			}
			return false;

		} catch (NumberFormatException e) {
			log.error("Invalid timestamp format: {}", e.getMessage());
			return true; // treat invalid timestamp as expired
		}
	}

	private void sendErrorResponse(HttpServletResponse response, int status, String message) throws IOException {
		response.setStatus(status);
		response.setContentType("application/json");

		CommonResponse<Object> commonResponse = new CommonResponse<>();
		commonResponse.setStatusCode(status);
		commonResponse.setMessage(message);
		commonResponse.setData(null);

		PrintWriter writer = response.getWriter();
		writer.write(new ObjectMapper().writeValueAsString(commonResponse));
		writer.flush();
	}


	private void throwException(HttpServletResponse response) throws IOException {
		response.setStatus(401);
		response.getWriter().write("Unauthorized request");
	}
}
