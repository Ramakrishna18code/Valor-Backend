package com.valor.auth;
import org.springframework.data.jpa.repository.*; import org.springframework.data.repository.query.Param; import org.springframework.stereotype.*; import org.springframework.transaction.annotation.Transactional; import org.springframework.security.crypto.password.PasswordEncoder; import org.springframework.beans.factory.annotation.Value; import io.jsonwebtoken.*; import io.jsonwebtoken.security.Keys; import java.nio.charset.StandardCharsets; import java.security.MessageDigest; import java.time.*; import java.util.*; import com.valor.communication.EmailEventService;
interface UserRepo extends JpaRepository<User,Long>{@Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE) @Query("select u from User u where u.email=:email") Optional<User> lockEmail(@Param("email") String email);@Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE) @Query("select u from User u where u.phone=:phone") Optional<User> lockPhone(@Param("phone") String phone);Optional<User> findByEmail(String e); Optional<User> findByPhone(String p);}
interface CustomerRepo extends JpaRepository<CustomerProfile,Long>{Optional<CustomerProfile> findByUserId(Long id);@Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE) @Query("select c from CustomerProfile c where c.id=:id") Optional<CustomerProfile> lockById(@Param("id") Long id);boolean existsByReferralCode(String code);}
interface TechRepo extends JpaRepository<TechnicianProfile,Long>{Optional<TechnicianProfile> findByUserId(Long id);}
interface OtpRepo extends JpaRepository<OtpVerification,Long>{@Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE) @Query("select o from OtpVerification o where o.id=:id") Optional<OtpVerification> lockRequest(@Param("id") Long id);Optional<OtpVerification> findTopByPhoneAndVerifiedAtIsNullOrderByCreatedAtDesc(String p);long countByPhoneAndCreatedAtAfter(String phone,LocalDateTime after);}
interface TokenRepo extends JpaRepository<RefreshToken,Long>{@Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE) @Query("select t from RefreshToken t where t.tokenHash=:hash") Optional<RefreshToken> lockHash(@Param("hash") String hash);@Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE) @Query("select t from RefreshToken t where t.sessionId=:sessionId") Optional<RefreshToken> lockSession(@Param("sessionId") String sessionId);Optional<RefreshToken> findByTokenHash(String h);Optional<RefreshToken> findBySessionId(String sessionId);}
interface OnboardingTokenRepo extends JpaRepository<OnboardingToken,Long>{@Lock(jakarta.persistence.LockModeType.PESSIMISTIC_WRITE) @Query("select t from OnboardingToken t join fetch t.user where t.tokenHash=:hash") Optional<OnboardingToken> lockHash(@Param("hash") String hash);}
@Service class AuthService {
 private final long superAdminSessionMinutes;
 private final UserRepo users; private final CustomerRepo customers; private final OtpRepo otps; private final TokenRepo tokens; private final OnboardingTokenRepo onboardingTokens; private final TechnicianApplicationRepository applications; private final PasswordEncoder encoder; private final JwtService jwt; private final OtpProvider otpProvider; private final Msg91OtpProperties otpProps; private final EmailEventService emails;
 AuthService(UserRepo u,CustomerRepo c,OtpRepo o,TokenRepo t,OnboardingTokenRepo onboardingTokens,TechnicianApplicationRepository applications,PasswordEncoder e,JwtService j,OtpProvider otpProvider,Msg91OtpProperties otpProps,EmailEventService emails,@Value("${super-admin.session-duration-minutes:30}") long superAdminSessionMinutes){if(superAdminSessionMinutes<1||superAdminSessionMinutes>1440)throw new IllegalStateException("SUPER_ADMIN_SESSION_DURATION_MINUTES must be between 1 and 1440 minutes");users=u;customers=c;otps=o;tokens=t;this.onboardingTokens=onboardingTokens;this.applications=applications;encoder=e;jwt=j;this.otpProvider=otpProvider;this.otpProps=otpProps;this.emails=emails;this.superAdminSessionMinutes=superAdminSessionMinutes;}
 String normEmail(String s){return s==null?null:s.trim().toLowerCase(Locale.ROOT);} String normPhone(String s){if(s==null)return null; String p=s.trim().replaceAll("[\\s\\-()]",""); if(!p.matches("\\+[1-9]\\d{7,14}")) throw new IllegalArgumentException("Invalid phone"); return p;}
 @Transactional User register(String email,String phone,String password,String name){email=normEmail(email);phone=normPhone(phone); if(email!=null&&!email.matches("[^\\s@]+@[^\\s@]+\\.[^\\s@]+"))throw new IllegalArgumentException("Invalid email"); if(password!=null&&(password.isBlank()||password.getBytes(StandardCharsets.UTF_8).length>72))throw new IllegalArgumentException("Invalid password"); if(email==null&&phone==null)throw new IllegalArgumentException("Email or phone required"); if(phone==null&&password==null)throw new IllegalArgumentException("Password required"); if(email!=null&&users.findByEmail(email).isPresent()||phone!=null&&users.findByPhone(phone).isPresent())throw new IllegalArgumentException("Registration unavailable"); User u=new User();u.setEmail(email);u.setPhone(phone);u.setPasswordHash(password==null?null:encoder.encode(password));u.setRole(Role.CUSTOMER);users.save(u);CustomerProfile p=new CustomerProfile();p.setUser(u);p.setFullName(name);p.setReferralCode(generateReferralCode(name));customers.save(p);return u;}
 User verifyEmailRegistration(User user){return user;}
 @Transactional User registerProfile(AuthDtos.Registration r) {
  User user=register(r.email(),r.phone(),r.password(),r.fullName());
  CustomerProfile profile=customers.findByUserId(user.getId()).orElseThrow();
  if(r.referralCode()!=null&&!r.referralCode().isBlank())profile.referralCode=claimReferralCode(r.referralCode(),r.fullName());
  profile.alternatePhone=r.alternatePhone();profile.companyName=r.companyName();profile.address=r.address();profile.hasLift=r.hasLift(); if (user.getEmail() != null) emails.customerWelcome(user.getId(), profile.fullName); return user;
 }
 @Transactional(noRollbackFor=IllegalArgumentException.class) User login(String identity,String password,Set<Role> allowed) {
  String key=normEmail(identity);
  User u=key!=null&&key.contains("@")?users.lockEmail(key).orElse(null):users.lockPhone(normPhone(identity)).orElse(null);
  if(u==null)throw new IllegalArgumentException("Authentication failed");
  var now=LocalDateTime.now();
    if(!allowed.contains(u.getRole())||!u.isActive()||u.isLocked()||u.getLockedUntil()!=null&&u.getLockedUntil().isAfter(now))throw new IllegalArgumentException("Authentication failed");
    if (u.getRole() == Role.TECHNICIAN && applications.findByEmailIgnoreCase(u.getEmail()).map(application -> !"APPROVED".equals(application.status)).orElse(false)) throw new IllegalArgumentException("Authentication failed");
  if(u.getPasswordHash()==null||!encoder.matches(password,u.getPasswordHash())) {
   int attempts=u.getFailedLoginAttempts()+1;u.setFailedLoginAttempts(attempts);
   if(attempts>=5)u.setLockedUntil(now.plusMinutes(15));users.saveAndFlush(u);throw new IllegalArgumentException("Authentication failed");
  }
  u.setFailedLoginAttempts(0);u.setLockedUntil(null);u.setLastLoginAt(now);users.save(u);return u;
 }
 @Transactional String[] session(User u){SessionResult result=sessionDetails(u);return new String[]{result.accessToken(),result.refreshToken()};}
 @Transactional SessionResult sessionDetails(User u){return sessionDetails(u,null,null);}
 private SessionResult sessionDetails(User u,LocalDateTime authenticatedAt,LocalDateTime sessionExpiresAt){LocalDateTime now=LocalDateTime.now();if(!u.isActive()||u.isLocked()||(u.getLockedUntil()!=null&&u.getLockedUntil().isAfter(now)))throw new IllegalArgumentException("Authentication failed");String raw=UUID.randomUUID().toString()+UUID.randomUUID().toString();RefreshToken t=new RefreshToken();t.setUser(u);t.setTokenHash(hash(raw));t.setSessionId(UUID.randomUUID().toString());t.setExpiresAt(now.plusDays(7));if(u.getRole()==Role.SUPER_ADMIN){t.setAuthenticatedAt(authenticatedAt==null?now:authenticatedAt);t.setSessionExpiresAt(sessionExpiresAt==null?now.plusMinutes(superAdminSessionMinutes):sessionExpiresAt);}tokens.saveAndFlush(t);return new SessionResult(jwt.issue(u,t.getSessionId()),raw,t.getAuthenticatedAt(),t.getSessionExpiresAt());}
 @Transactional(noRollbackFor=IllegalArgumentException.class) SessionResult refreshDetails(String raw){LocalDateTime now=LocalDateTime.now();RefreshToken t=tokens.lockHash(hash(raw)).orElseThrow(()->new IllegalArgumentException("Invalid refresh token"));User user=t.getUser();if(!user.isActive()||user.isLocked()||user.getLockedUntil()!=null&&user.getLockedUntil().isAfter(now)) throw new IllegalArgumentException("Invalid refresh token");if(t.getRevokedAt()!=null||t.getExpiresAt().isBefore(now)||fixedExpired(t,now)) { t.setRevokedAt(now); tokens.save(t); throw new IllegalArgumentException("Invalid refresh token"); }t.setRevokedAt(now);tokens.save(t);return user.getRole()==Role.SUPER_ADMIN?sessionDetails(user,t.getAuthenticatedAt(),t.getSessionExpiresAt()):sessionDetails(user);}
 @Transactional(noRollbackFor=IllegalArgumentException.class) String[] refresh(String raw){SessionResult result=refreshDetails(raw);return new String[]{result.accessToken(),result.refreshToken()};}
 @Transactional void recordActivity(Long userId, String sessionId) { if(sessionId==null||sessionId.isBlank()) throw new IllegalArgumentException("Session activity unavailable"); RefreshToken t=tokens.lockSession(sessionId).orElseThrow(()->new IllegalArgumentException("Session expired")); LocalDateTime now=LocalDateTime.now(); if(!t.getUser().getId().equals(userId)||t.getRevokedAt()!=null||t.getExpiresAt().isBefore(now)||fixedExpired(t,now)){t.setRevokedAt(now);tokens.save(t);throw new IllegalArgumentException("Session expired");} }
 @Transactional(readOnly=true) boolean validAccessSession(String sessionId, User user) { if(user.getRole()!=Role.SUPER_ADMIN) return true; if(sessionId==null||sessionId.isBlank()) return false; RefreshToken t=tokens.findBySessionId(sessionId).orElse(null); LocalDateTime now=LocalDateTime.now(); return t!=null&&t.getUser().getId().equals(user.getId())&&t.getRevokedAt()==null&&!t.getExpiresAt().isBefore(now)&&!fixedExpired(t,now); }
 @Transactional(readOnly=true) SessionMetadata metadata(String sessionId, User user){if(user.getRole()!=Role.SUPER_ADMIN||sessionId==null)return new SessionMetadata(null,null);RefreshToken t=tokens.findBySessionId(sessionId).orElse(null);return t==null?new SessionMetadata(null,null):new SessionMetadata(t.getAuthenticatedAt(),t.getSessionExpiresAt());}
 private boolean fixedExpired(RefreshToken t,LocalDateTime now){return t.getUser().getRole()==Role.SUPER_ADMIN&&t.getSessionExpiresAt()!=null&&!t.getSessionExpiresAt().isAfter(now);}

 @Transactional AuthDtos.OtpSent sendOtpRequest(String phone) {
  phone=normPhone(phone);var now=LocalDateTime.now();
  // Serialize issuance for an existing identity so the active-challenge and
  // hourly-rate checks cannot both pass concurrently.
  users.lockPhone(phone);
  var recent=otps.findTopByPhoneAndVerifiedAtIsNullOrderByCreatedAtDesc(phone);
  if(recent.isPresent() && (recent.get().lastSentAt!=null&&recent.get().lastSentAt.isAfter(now.minusSeconds(10)) || recent.get().lockedUntil!=null&&recent.get().lockedUntil.isAfter(now)))throw new IllegalArgumentException("OTP unavailable");
  if(otps.countByPhoneAndCreatedAtAfter(phone,now.minusHours(1))>=20)throw new IllegalArgumentException("OTP unavailable");
  String code=String.valueOf(100000+new java.security.SecureRandom().nextInt(900000));
  OtpVerification o=new OtpVerification();o.phone=phone;o.otpHash=encoder.encode(code);o.expiresAt=now.plusSeconds(otpProps.otpExpirySeconds());o.lastSentAt=now;otps.saveAndFlush(o);
  OtpProviderResult sent=otpProvider.send(new OtpProviderRequest(phone,code,o.id,"otp-send:"+o.id));
  o.provider=sent.provider();o.providerReference=sent.providerReference();if(!sent.success())throw new IllegalArgumentException("OTP unavailable");
  return new AuthDtos.OtpSent(o.id,o.expiresAt,true,code);
 }
 String generateReferralCode(String name){String prefix=(name==null?"USER":name).replaceAll("[^A-Za-z0-9]","").toUpperCase(Locale.ROOT);if(prefix.length()>4)prefix=prefix.substring(0,4);if(prefix.isBlank())prefix="USER";for(int i=0;i<20;i++){String code="VAL-"+prefix+"-"+String.format("%06d",new java.security.SecureRandom().nextInt(1_000_000));if(!customers.existsByReferralCode(code))return code;}throw new IllegalStateException("Referral code unavailable");}
 String claimReferralCode(String code,String name){String clean=code==null?null:code.trim().toUpperCase(Locale.ROOT);if(clean==null||clean.isBlank())return generateReferralCode(name);if(!clean.matches("[A-Z0-9-]{4,32}"))throw new IllegalArgumentException("Invalid referral code");if(customers.existsByReferralCode(clean))throw new IllegalArgumentException("Referral code already exists");return clean;}
 @Transactional AuthDtos.OtpSent resendOtpRequest(String phone,Long requestId) {
  phone=normPhone(phone);var now=LocalDateTime.now();OtpVerification o=otps.lockRequest(requestId).orElseThrow(()->new IllegalArgumentException("OTP unavailable"));
  if(!o.phone.equals(phone)||o.verifiedAt!=null||!o.expiresAt.isAfter(now)||o.lockedUntil!=null&&o.lockedUntil.isAfter(now)||o.lastSentAt!=null&&o.lastSentAt.isAfter(now.minusSeconds(10)))throw new IllegalArgumentException("OTP unavailable");
  String code=String.valueOf(100000+new java.security.SecureRandom().nextInt(900000));o.otpHash=encoder.encode(code);o.resendCount++;o.lastSentAt=now;o.expiresAt=now.plusSeconds(otpProps.otpExpirySeconds());
  OtpProviderResult sent=otpProvider.resend(new OtpProviderRequest(phone,code,o.id,"otp-resend:"+o.id+":"+o.resendCount));
  o.provider=sent.provider();o.providerReference=sent.providerReference();otps.saveAndFlush(o);if(!sent.success())throw new IllegalArgumentException("OTP unavailable");
  return new AuthDtos.OtpSent(o.id,o.expiresAt,true,code);
 }
 @Transactional(noRollbackFor=IllegalArgumentException.class) User verifyOtpRequest(String phone,String code,Long requestId) {
  OtpVerification o=otps.lockRequest(requestId).orElseThrow(()->new IllegalArgumentException("OTP invalid"));
  var now=LocalDateTime.now();
  if(!o.phone.equals(normPhone(phone))||o.verifiedAt!=null||!o.expiresAt.isAfter(now)||o.attemptsRemaining<=0||o.lockedUntil!=null&&o.lockedUntil.isAfter(now))throw new IllegalArgumentException("OTP invalid");
  if(!encoder.matches(code,o.otpHash)){o.attemptsRemaining--;if(o.attemptsRemaining<=0)o.lockedUntil=now.plusMinutes(15);otps.saveAndFlush(o);throw new IllegalArgumentException("OTP invalid");}
  User u=users.findByPhone(o.phone).orElseThrow(()->new IllegalArgumentException("OTP invalid"));
  if(u.getRole()!=Role.CUSTOMER||!u.isActive()||u.isLocked()||u.getLockedUntil()!=null&&u.getLockedUntil().isAfter(now))throw new IllegalArgumentException("OTP invalid");
  CustomerProfile profile=customers.findByUserId(u.getId()).orElseThrow(()->new IllegalArgumentException("OTP invalid"));
  if(!profile.active||!"ACTIVE".equals(profile.status))throw new IllegalArgumentException("OTP invalid");
  o.verifiedAt=now;o.user=u;u.setPhoneVerified(true);users.save(u);otps.save(o);return u;
 }
 @Transactional void logoutOwned(String raw,Long userId) {
  tokens.findByTokenHash(hash(raw)).ifPresent(t->{if(!t.getUser().getId().equals(userId))throw new org.springframework.security.access.AccessDeniedException("You do not have permission to access this information.");t.setRevokedAt(LocalDateTime.now());});
 }
 @Transactional String createOnboardingToken(User user) {
  String raw=UUID.randomUUID().toString()+UUID.randomUUID();
  OnboardingToken token=new OnboardingToken();token.user=user;token.tokenHash=hash(raw);token.expiresAt=LocalDateTime.now().plusHours(24);onboardingTokens.saveAndFlush(token);return raw;
 }
 @Transactional(noRollbackFor=IllegalArgumentException.class) void setPassword(String raw,String password) {
  if(raw==null||raw.isBlank()||password==null||password.isBlank()||password.getBytes(StandardCharsets.UTF_8).length>72)throw new IllegalArgumentException("Set-password token invalid");
  OnboardingToken token=onboardingTokens.lockHash(hash(raw)).orElseThrow(()->new IllegalArgumentException("Set-password token invalid"));
  if(token.usedAt!=null||!token.expiresAt.isAfter(LocalDateTime.now()))throw new IllegalArgumentException("Set-password token invalid");
  token.user.setPasswordHash(encoder.encode(password));token.usedAt=LocalDateTime.now();users.save(token.user);onboardingTokens.save(token);
 }
 static String hash(String s){try{return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(s.getBytes(StandardCharsets.UTF_8)));}catch(Exception e){throw new IllegalStateException(e);}}
}
record SessionResult(String accessToken,String refreshToken,java.time.LocalDateTime authenticatedAt,java.time.LocalDateTime sessionExpiresAt) {}
record SessionMetadata(java.time.LocalDateTime authenticatedAt,java.time.LocalDateTime sessionExpiresAt) {}
