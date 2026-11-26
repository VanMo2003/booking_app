package com.vanmo.booking_app_be.service.impl;

import java.text.ParseException;
import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.Date;
import java.util.List;
import java.util.StringJoiner;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.security.core.Authentication;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.security.crypto.bcrypt.BCryptPasswordEncoder;
import org.springframework.security.crypto.password.PasswordEncoder;
import org.springframework.security.oauth2.jwt.Jwt;
import org.springframework.security.oauth2.server.resource.authentication.JwtAuthenticationToken;
import org.springframework.stereotype.Service;

import com.nimbusds.jose.*;
import com.nimbusds.jose.crypto.MACSigner;
import com.nimbusds.jose.crypto.MACVerifier;
import com.nimbusds.jwt.JWTClaimsSet;
import com.nimbusds.jwt.SignedJWT;
import com.vanmo.booking_app_be.dto.request.AuthenticationRequest;
import com.vanmo.booking_app_be.dto.request.IntrospectRequest;
import com.vanmo.booking_app_be.dto.request.RefreshTokenRequest;
import com.vanmo.booking_app_be.dto.response.AuthenticationResponse;
import com.vanmo.booking_app_be.dto.response.IntrospectResponse;
import com.vanmo.booking_app_be.entity.*;
import com.vanmo.booking_app_be.entity.enums.Role;
import com.vanmo.booking_app_be.exception.AppException;
import com.vanmo.booking_app_be.exception.ErrorCode;
import com.vanmo.booking_app_be.mapper.CustomerMapper;
import com.vanmo.booking_app_be.mapper.EmployeeMapper;
import com.vanmo.booking_app_be.mapper.HotelChainMapper;
import com.vanmo.booking_app_be.mapper.HotelMapper;
import com.vanmo.booking_app_be.repository.*;
import com.vanmo.booking_app_be.service.AuthenticationService;

import lombok.AccessLevel;
import lombok.RequiredArgsConstructor;
import lombok.experimental.FieldDefaults;
import lombok.experimental.NonFinal;

@Service
@RequiredArgsConstructor
@FieldDefaults(level = AccessLevel.PRIVATE, makeFinal = true)
public class AuthenticationServiceImpl implements AuthenticationService {
    /**
     * A bcrypt hash (same cost 10 as real passwords) of a random value nobody kept, so it matches no password. Checked
     * against when the username does not exist, so that branch takes as long as a real one.
     */
    static final String TIMING_DUMMY_HASH = "$2a$10$9ZugtoAXj2wxDgZiO3DZQ.5LT9KUuZPCLisVDf.fySjdb3eShNuJG";

    @NonFinal
    @Value("${jwt.valid-duration}")
    protected long VALID_DURATION;

    @NonFinal
    @Value("${jwt.refreshable-duration}")
    protected long REFRESHABLE_DURATION;

    static Logger log = LoggerFactory.getLogger(AuthenticationService.class);
    AccountRepository accountRepository;
    InvalidatedRepository invalidatedRepository;
    HotelRepository hotelRepository;
    HotelChainRepository hotelChainRepository;
    CustomerRepository customerRepository;
    EmployeeRepository employeeRepository;
    HotelMapper hotelMapper;
    HotelChainMapper hotelChainMapper;
    CustomerMapper customerMapper;
    EmployeeMapper employeeMapper;

    @NonFinal
    @Value("${jwt.signer-key}")
    protected String SIGNER_KEY;

    @Override
    public IntrospectResponse introspect(IntrospectRequest request) throws ParseException, JOSEException {
        var token = request.getToken();

        boolean isValid = true;
        try {
            verifyToken(token);
        } catch (AppException e) {
            isValid = false;
        }

        return IntrospectResponse.builder().valid(isValid).build();
    }

    @Override
    public AuthenticationResponse authenticated(AuthenticationRequest request) {
        PasswordEncoder passwordEncoder = new BCryptPasswordEncoder(10);
        String password = request.getPassword() == null ? "" : request.getPassword();
        Account account =
                accountRepository.findByUsername(request.getUsername()).orElse(null);
        // Run bcrypt even when the username does not exist. Answering an unknown name at once and a known one
        // only after ~100 ms of hashing tells a caller which usernames are real just by timing the reply.
        String hash = account == null || account.getPassword() == null ? TIMING_DUMMY_HASH : account.getPassword();
        boolean authenticated = passwordEncoder.matches(password, hash) && account != null;

        if (!authenticated) throw new AppException(ErrorCode.INCORRECT_ACCOUNT_OR_PASSWORD);
        // After the password check, so the lock is only news to someone who knows the password.
        if (account.isLockedOut()) throw new AppException(ErrorCode.ACCOUNT_LOCKED);

        String jit = UUID.randomUUID().toString();
        var accessToken = generateToken(account, "ACCESS", jit);
        var refreshToken = generateToken(account, "REFRESH", jit);

        AuthenticationResponse authenticationResponse = AuthenticationResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .authenticated(true)
                .role(account.getRole())
                .build();

        switch (account.getRole()) {
            case Role.ADMIN:
                break;
            case Role.HOTEL_OWNER:
                HotelChain hotelChain = hotelChainRepository.findByAccount_Id(account.getId());
                if (hotelChain == null) {
                    authenticationResponse.setAccountId(account.getId());
                } else {
                    authenticationResponse.setHotelChain(hotelChainMapper.toResponse(hotelChain));
                }
                break;
            case Role.CUSTOMER:
                Customer customer = customerRepository.findByAccount_Id(account.getId());
                if (customer == null) {
                    authenticationResponse.setAccountId(account.getId());
                }
                authenticationResponse.setCustomer(customerMapper.toResponse(customer));
                break;
            case Role.HOTEL_MANAGER:
                List<Hotel> hotels = hotelRepository.findAllByAccount_Id(account.getId());
                authenticationResponse.setHotels(
                        hotels.stream().map(hotelMapper::toResponse).toList());
                break;
            case Role.STAFF:
                Employee employee = employeeRepository.findByAccount_Id(account.getId());
                if (employee == null) {
                    authenticationResponse.setAccountId(account.getId());
                }
                authenticationResponse.setEmployee(employeeMapper.toResponse(employee));
                break;
        }

        return authenticationResponse;
    }

    @Override
    public AuthenticationResponse refreshToken(RefreshTokenRequest request) throws ParseException, JOSEException {
        SignedJWT signJWT = verifyToken(request.getToken());

        var claims = signJWT.getJWTClaimsSet();

        if (!"REFRESH".equals(claims.getStringClaim("token_type"))) {
            throw new AppException(ErrorCode.UN_AUTHENTICATED);
        }

        var jit = claims.getJWTID();
        var expiryTime = claims.getExpirationTime();

        invalidatedRepository.save(
                InvalidatedToken.builder().id(jit).expiryTime(expiryTime).build());

        String username = claims.getSubject();

        Account account = accountRepository
                .findByUsername(username)
                .orElseThrow(() -> new AppException(ErrorCode.UN_AUTHENTICATED));
        if (account.isLockedOut()) {
            throw new AppException(ErrorCode.ACCOUNT_LOCKED);
        }
        // A refresh token from before a password change must not mint new sessions.
        if (account.issuedBeforeCredentialsChange(claims.getIssueTime())) {
            throw new AppException(ErrorCode.UN_AUTHENTICATED);
        }

        String jitNew = UUID.randomUUID().toString();
        var accessToken = generateToken(account, "ACCESS", jitNew);
        var refreshToken = generateToken(account, "REFRESH", jitNew);

        return AuthenticationResponse.builder()
                .accessToken(accessToken)
                .refreshToken(refreshToken)
                .authenticated(true)
                .build();
    }

    @Override
    public void logout() throws ParseException, JOSEException {
        Authentication authentication = SecurityContextHolder.getContext().getAuthentication();

        if (!(authentication instanceof JwtAuthenticationToken jwtAuth)) {
            throw new RuntimeException("Unauthenticated");
        }

        Jwt jwt = jwtAuth.getToken();
        String tokenValue = jwt.getTokenValue();

        SignedJWT signedJWT = verifyToken(tokenValue);

        var claims = signedJWT.getJWTClaimsSet();
        // Logout arrives with the ACCESS token, but its refresh token shares the jti and lives far longer. Revoking
        // only until the access token's expiry let the refresh token mint new tokens once that row was gone.
        Date expiryTime = revokeUntil(claims.getIssueTime(), claims.getExpirationTime(), REFRESHABLE_DURATION);

        invalidatedRepository.save(InvalidatedToken.builder()
                .id(claims.getJWTID())
                .expiryTime(expiryTime)
                .build());
    }

    /**
     * How long a jti must stay revoked: until the later of the presented token's own expiry and the expiry of the
     * refresh token issued with it (issue time + refreshable duration). A token with no issue time falls back to
     * its own expiry plus a full refresh lifetime, which is never too short.
     */
    static Date revokeUntil(Date issuedAt, Date ownExpiry, long refreshableSeconds) {
        long refreshMillis = refreshableSeconds * 1000;
        long companion = issuedAt != null
                ? issuedAt.getTime() + refreshMillis
                : (ownExpiry == null ? System.currentTimeMillis() : ownExpiry.getTime()) + refreshMillis;
        long own = ownExpiry == null ? 0 : ownExpiry.getTime();
        return new Date(Math.max(own, companion));
    }

    private SignedJWT verifyToken(String token) throws ParseException, JOSEException {
        // A missing or unreadable token is simply not a valid one: it used to surface as a NullPointerException or
        // ParseException, i.e. a 500 from /auth/introspect and /auth/refreshToken.
        if (token == null || token.isBlank()) {
            throw new AppException(ErrorCode.UN_AUTHENTICATED);
        }
        SignedJWT signedJWT;
        try {
            signedJWT = SignedJWT.parse(token.strip());
        } catch (ParseException e) {
            throw new AppException(ErrorCode.UN_AUTHENTICATED);
        }
        JWSVerifier verifier = new MACVerifier(SIGNER_KEY.getBytes());

        var verified = signedJWT.verify(verifier);
        if (!verified) throw new AppException(ErrorCode.UN_AUTHENTICATED);

        Date expiryTime = signedJWT.getJWTClaimsSet().getExpirationTime();

        if (expiryTime == null || expiryTime.before(new Date())) throw new AppException(ErrorCode.UN_AUTHENTICATED);

        if (invalidatedRepository.existsById(signedJWT.getJWTClaimsSet().getJWTID()))
            throw new AppException(ErrorCode.UN_AUTHENTICATED);
        return signedJWT;
    }

    private String generateToken(Account account, String tokenType, String jit) {
        long duration = tokenType.equals("ACCESS") ? VALID_DURATION : REFRESHABLE_DURATION;
        JWTClaimsSet jwtClaimsSet = new JWTClaimsSet.Builder()
                .subject(account.getUsername())
                .issuer("vanmo.com") // domain
                .issueTime(new Date())
                .expirationTime(new Date(
                        Instant.now().plus(duration, ChronoUnit.SECONDS).toEpochMilli())) // thời gian hết hạn
                .jwtID(jit)
                .claim("scope", buildScope(account))
                .claim("token_type", tokenType)
                .build();

        try {
            JWSHeader header = new JWSHeader(JWSAlgorithm.HS512);

            Payload payload = new Payload(jwtClaimsSet.toJSONObject());

            JWSObject jwsObject = new JWSObject(header, payload);

            jwsObject.sign(new MACSigner(SIGNER_KEY.getBytes()));
            return jwsObject.serialize();
        } catch (JOSEException e) {
            log.error("Cannot create token ", e);
            throw new RuntimeException(e);
        }
    }

    private String buildScope(Account account) {
        StringJoiner stringJoiner = new StringJoiner(" ");
        if (account.getRole() != null) stringJoiner.add("ROLE_" + account.getRole());

        return stringJoiner.toString();
    }
}
