package com.team.backend.security;

import com.google.firebase.auth.FirebaseAuth;
import com.google.firebase.auth.FirebaseToken;
import com.team.backend.config.FirebaseConfig;
import com.team.backend.entity.RoleUtilisateur;
import com.team.backend.entity.Utilisateur;
import com.team.backend.repository.UtilisateurRepository;
import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.security.authentication.UsernamePasswordAuthenticationToken;
import org.springframework.security.core.authority.SimpleGrantedAuthority;
import org.springframework.security.core.context.SecurityContextHolder;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

import java.io.IOException;
import java.util.Collections;
import java.util.Optional;

@Component
public class FirebaseAuthenticationFilter extends OncePerRequestFilter {

    private final FirebaseConfig firebaseConfig;
    private final UtilisateurRepository utilisateurRepository;
    private final JwtTokenService jwtTokenService;

    public FirebaseAuthenticationFilter(
        FirebaseConfig firebaseConfig,
        UtilisateurRepository utilisateurRepository,
        JwtTokenService jwtTokenService
    ) {
        this.firebaseConfig = firebaseConfig;
        this.utilisateurRepository = utilisateurRepository;
        this.jwtTokenService = jwtTokenService;
    }

    @Override
    protected void doFilterInternal(
        HttpServletRequest request,
        HttpServletResponse response,
        FilterChain filterChain
    ) throws ServletException, IOException {

        String authHeader = request.getHeader("Authorization");
        if (authHeader != null && authHeader.startsWith("Bearer ")) {
            String token = authHeader.substring(7).trim();
            if (!token.isEmpty()) {
                try {
                    TokenClaims claims = verifyTokenClaims(token);
                    if (claims != null && (claims.uid != null || claims.email != null)) {
                        Optional<Utilisateur> optUser = claims.uid != null
                            ? utilisateurRepository.findByFirebaseUid(claims.uid)
                            : Optional.empty();
                        if (optUser.isEmpty() && claims.email != null) {
                            optUser = utilisateurRepository.findByEmail(claims.email);
                        }

                        if (optUser.isPresent()) {
                            Utilisateur u = optUser.get();
                            if (!u.isActif()) {
                                response.setStatus(HttpServletResponse.SC_FORBIDDEN);
                                response.setContentType("application/json");
                                response.getWriter().write("{\"message\":\"Ce compte a été désactivé par un administrateur.\"}");
                                return;
                            }
                            AuthenticatedUser principal = new AuthenticatedUser(
                                u.getFirebaseUid(),
                                u.getEmail(),
                                u.getNom(),
                                u.getId(),
                                u.getRole(),
                                u.isActif()
                            );
                            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                                principal,
                                null,
                                Collections.singletonList(new SimpleGrantedAuthority("ROLE_" + u.getRole().name()))
                            );
                            SecurityContextHolder.getContext().setAuthentication(authentication);
                        } else if (claims.fromFirebase) {
                            // Cryptographically verified Firebase user about to sync (/api/users/sync)
                            AuthenticatedUser principal = new AuthenticatedUser(
                                claims.uid,
                                claims.email,
                                claims.name != null ? claims.name : "Utilisateur",
                                null,
                                RoleUtilisateur.CANDIDAT,
                                true
                            );
                            UsernamePasswordAuthenticationToken authentication = new UsernamePasswordAuthenticationToken(
                                principal,
                                null,
                                Collections.singletonList(new SimpleGrantedAuthority("ROLE_CANDIDAT"))
                            );
                            SecurityContextHolder.getContext().setAuthentication(authentication);
                        }
                    }
                } catch (Exception ignored) {
                    // Invalid or forged token leaves SecurityContext unauthenticated
                }
            }
        }

        filterChain.doFilter(request, response);
    }

    private TokenClaims verifyTokenClaims(String token) throws Exception {
        // 1. Verify HMAC-SHA256 signed backend JWT
        Optional<JwtTokenService.JwtClaims> jwtClaims = jwtTokenService.verifyToken(token);
        if (jwtClaims.isPresent()) {
            JwtTokenService.JwtClaims c = jwtClaims.get();
            return new TokenClaims(c.uid(), c.email(), c.name(), false);
        }

        // 2. If Firebase Admin SDK is configured with a service account, verify cryptographically
        if (firebaseConfig.isFirebaseInitialized()) {
            FirebaseToken decodedToken = FirebaseAuth.getInstance().verifyIdToken(token);
            return new TokenClaims(decodedToken.getUid(), decodedToken.getEmail(), decodedToken.getName(), true);
        }

        return null;
    }

    private record TokenClaims(String uid, String email, String name, boolean fromFirebase) {}
}
