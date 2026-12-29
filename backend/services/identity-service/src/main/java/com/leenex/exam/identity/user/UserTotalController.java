package com.leenex.exam.identity.user;

import java.time.Duration;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** How many students have an account: always the real number. The home page decides from when it is shown. */
@RestController
public class UserTotalController {

    private final UserRepository users;

    public UserTotalController(UserRepository users) {
        this.users = users;
    }

    public record Total(int students) {
    }

    @GetMapping("/api/users/total")
    public ResponseEntity<Total> total() {
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic())
                .body(new Total(users.countStudents()));
    }
}
