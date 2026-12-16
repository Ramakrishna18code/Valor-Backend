package com.valor.auth;
import io.swagger.v3.oas.annotations.Operation;

import com.valor.response.ApiResponse;
import jakarta.validation.Valid;
import org.springframework.web.bind.annotation.*;
import org.springframework.core.env.Environment;
import org.springframework.core.env.Profiles;
import java.util.Set;
import static com.valor.auth.AuthDtos.*;

@RestController @RequestMapping("/api/v1")
class AuthController {
    private final AuthService auth; private final AssetIdentityAccess identities;
    private final CustomerRepo customers; private final TechRepo technicians; private final Environment env;
    private final EmailRegistrationService emailRegistrations;
    AuthController(AuthService auth,AssetIdentityAccess identities,CustomerRepo customers,TechRepo technicians,Environment env,EmailRegistrationService emailRegistrations) {
        this.auth=auth;this.identities=identities;this.customers=customers;this.technicians=technicians;this.env=env;this.emailRegistrations=emailRegistrations;
    }
    private ApiResponse<Authentication> ok(User user) {
        SessionResult tokens=auth.sessionDetails(user);CurrentUser me=summary(user, tokens.authenticatedAt(), tokens.sessionExpiresAt());
        return ApiResponse.success("Authenticated",new Authentication(tokens.accessToken(),tokens.refreshToken(),user.getRole(),user.getId(),me.customerProfile(),me.technicianProfile(),tokens.authenticatedAt(),tokens.sessionExpiresAt()),200);
    }
    private CurrentUser summary(User u) {
        SessionMetadata session = u.getRole() == Role.SUPER_ADMIN
                ? auth.metadata(identities.sessionId(), u)
                : new SessionMetadata(null, null);
        return summary(u, session.authenticatedAt(), session.sessionExpiresAt());
    }
    private CurrentUser summary(User u,java.time.LocalDateTime authenticatedAt,java.time.LocalDateTime sessionExpiresAt) {
        CustomerSummary customer=customers.findByUserId(u.getId()).map(p->new CustomerSummary(p.id,p.fullName,u.getEmail(),u.getPhone(),p.alternatePhone,p.companyName,p.address,p.status,p.active,p.referralCode)).orElse(null);
        TechnicianSummary technician=technicians.findByUserId(u.getId()).map(p->new TechnicianSummary(p.id,p.employeeId,p.assignedArea,p.specialization,p.availabilityStatus,p.active)).orElse(null);
        return new CurrentUser(u.getId(),u.getRole(),u.getEmail(),u.getPhone(),customer,technician,authenticatedAt,sessionExpiresAt);
    }
    @Operation(operationId="register")
    @PostMapping("/auth/register") ApiResponse<Authentication> register(@Valid @RequestBody Registration r) {
        throw new IllegalArgumentException("Use email registration verification");
    }
    @PostMapping("/auth/register/email/start") ApiResponse<EmailRegistrationDtos.Started> emailStart(@Valid @RequestBody EmailRegistrationDtos.Start r){return ApiResponse.success("Verification email accepted",emailRegistrations.start(r),200);}
    @PostMapping("/auth/register/email/resend") ApiResponse<EmailRegistrationDtos.Started> emailResend(@Valid @RequestBody EmailRegistrationDtos.Resend r){return ApiResponse.success("Verification email accepted",emailRegistrations.resend(r.challengeId()),200);}
    @PostMapping("/auth/register/email/verify") ApiResponse<Authentication> emailVerify(@Valid @RequestBody EmailRegistrationDtos.Verify r){return ok(auth.verifyEmailRegistration(emailRegistrations.verify(r.challengeId(),r.otp())));}
    @Operation(operationId="loginCustomer")
    @PostMapping("/auth/login/customer") ApiResponse<Authentication> loginCustomer(@Valid @RequestBody CustomerLogin r) {
        return ok(auth.login(r.identity(),r.password(),Set.of(Role.CUSTOMER)));
    }
    private User emailLogin(EmailLogin r,Set<Role> roles) {
        String email=auth.normEmail(r.email());
        if(email==null||!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+")) throw new IllegalArgumentException("Authentication failed");
        return auth.login(email,r.password(),roles);
    }
    @Operation(operationId="loginAdmin")
    @PostMapping("/auth/login/admin") ApiResponse<Authentication> loginAdmin(@Valid @RequestBody EmailLogin r) {return ok(emailLogin(r,Set.of(Role.ADMIN,Role.SUPER_ADMIN)));}
    @Operation(operationId="loginTechnician")
    @PostMapping("/auth/login/technician") ApiResponse<Authentication> loginTechnician(@Valid @RequestBody EmailLogin r) {return ok(emailLogin(r,Set.of(Role.TECHNICIAN)));}
    @Operation(operationId="sendOtp")
    @PostMapping("/auth/otp/send") ApiResponse<OtpSent> sendOtp(@Valid @RequestBody OtpSend r) {
        if(env.acceptsProfiles(Profiles.of("prod")) || !env.acceptsProfiles(Profiles.of("dev","test")))
            throw new IllegalArgumentException("OTP delivery unavailable");
        return ApiResponse.success("Development OTP generated",auth.sendOtpRequest(r.phone()),200);
    }
    @Operation(operationId="resendOtp")
    @PostMapping("/auth/otp/resend") ApiResponse<OtpSent> resendOtp(@Valid @RequestBody OtpResend r) {
        if(env.acceptsProfiles(Profiles.of("prod")) || !env.acceptsProfiles(Profiles.of("dev","test")))
            throw new IllegalArgumentException("OTP delivery unavailable");
        return ApiResponse.success("Development OTP resent",auth.resendOtpRequest(r.phone(),r.requestId()),200);
    }
    @Operation(operationId="verifyOtp")
    @PostMapping("/auth/otp/verify") ApiResponse<Authentication> verifyOtp(@Valid @RequestBody OtpVerify r) {return ok(auth.verifyOtpRequest(r.phone(),r.otp(),r.requestId()));}
    @Operation(operationId="refresh")
    @PostMapping("/auth/refresh") ApiResponse<Rotation> refresh(@Valid @RequestBody Refresh r) {
        SessionResult tokens=auth.refreshDetails(r.refreshToken());return ApiResponse.success("Token refreshed",new Rotation(tokens.accessToken(),tokens.refreshToken(),tokens.authenticatedAt(),tokens.sessionExpiresAt()),200);
    }
    @Operation(operationId="setPassword")
    @PostMapping("/auth/set-password") ApiResponse<Void> setPassword(@Valid @RequestBody SetPassword r) {
        auth.setPassword(r.token(), r.password()); return ApiResponse.success("Password set", null, 200);
    }
    @Operation(operationId="logout")
    @PostMapping("/auth/logout") ApiResponse<Void> logout(@Valid @RequestBody Refresh r) {auth.logoutOwned(r.refreshToken(),identities.actor().getId());return ApiResponse.success("Logged out",null,200);}
    @PostMapping("/auth/activity") ApiResponse<Void> activity() { auth.recordActivity(identities.actor().getId(), identities.sessionId()); return ApiResponse.success("Activity recorded",null,200); }
    @Operation(operationId="me")
    @GetMapping("/me") ApiResponse<CurrentUser> me() {return ApiResponse.success("Current user",summary(identities.actor()),200);}
}
