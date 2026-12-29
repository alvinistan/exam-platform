package com.leenex.exam.identity.user;

import java.time.Duration;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * How many students have an account, for the home page. Always the real number; below the starting value there is none,
 * so the page says nothing rather than something untrue.
 */
@RestController
public class UserTotalController {

    private final UserRepository users;
    private final int from;

    public UserTotalController(UserRepository users, @Value("${identity.public-student-count-from:67}") int from) {
        this.users = users;
        this.from = from;
    }

    /** @param students null while there are fewer than the starting value */
    public record Total(Integer students) {
    }

    @GetMapping("/api/users/total")
    public ResponseEntity<Total> total() {
        int students = users.countStudents();
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofMinutes(1)).cachePublic())
                .body(new Total(students >= from ? students : null));
    }
}
