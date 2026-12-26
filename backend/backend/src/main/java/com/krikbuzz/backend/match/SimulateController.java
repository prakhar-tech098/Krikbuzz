//package com.krikbuzz.backend.match;
//
//import com.krikbuzz.backend.entity.Match;
//import com.krikbuzz.backend.exception.ApiException;
//import lombok.RequiredArgsConstructor;
//import org.springframework.http.HttpStatus;
//import org.springframework.security.core.annotation.AuthenticationPrincipal;
//import org.springframework.security.core.userdetails.UserDetails;
//import org.springframework.web.bind.annotation.PathVariable;
//import org.springframework.web.bind.annotation.PostMapping;
//import org.springframework.web.bind.annotation.RequestMapping;
//import org.springframework.web.bind.annotation.RequestParam;
//import org.springframework.web.bind.annotation.RestController;
//
//import java.util.Map;
//
///** Contract endpoint: POST /api/matches/{id}/simulate (admin only) starts a fresh simulated match. */
//@RestController
//@RequestMapping("/api/matches/{id}/simulate")
//@RequiredArgsConstructor
//public class SimulateController {
//
//    private final MatchLifecycleService lifecycle;
//
//    @PostMapping
//    public Map<String, Object> simulate(@PathVariable String id,
//                                        @RequestParam(defaultValue = "T20") MatchFormat format,
//                                        @AuthenticationPrincipal UserDetails principal) {
//        boolean admin = principal != null
//                && principal.getAuthorities().stream().anyMatch(a -> "ROLE_ADMIN".equals(a.getAuthority()));
//        if (!admin) {
//            throw new ApiException(HttpStatus.FORBIDDEN, "Only an admin can control the simulation");
//        }
//        lifecycle.resetMatchData(id, format);
//        Match match = lifecycle.getMatch(id);
//        return Map.of(
//                "matchId", id,
//                "matchCycleId", match.getActiveCycleId(),
//                "status", match.getStatus(),
//                "format", format.name());
//    }
//}