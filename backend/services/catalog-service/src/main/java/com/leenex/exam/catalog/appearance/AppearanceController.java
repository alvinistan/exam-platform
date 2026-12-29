package com.leenex.exam.catalog.appearance;

import com.leenex.exam.catalog.appearance.Appearance.ButtonShape;
import com.leenex.exam.catalog.appearance.Appearance.ChapterLayout;
import com.leenex.exam.catalog.appearance.Appearance.HomeGradient;
import com.leenex.exam.catalog.appearance.Appearance.HomeLayout;
import com.leenex.exam.catalog.appearance.Appearance.PageWidth;
import com.leenex.exam.catalog.media.MediaService;
import com.leenex.exam.catalog.support.Requests;
import com.leenex.exam.platform.security.CurrentUser;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Pattern;
import java.util.Locale;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.security.access.prepost.PreAuthorize;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RestController;

/** The site's look: public to read (every page needs it), administrators only to change. */
@RestController
public class AppearanceController {

    private final AppearanceService appearance;
    private final MediaService media;

    public AppearanceController(AppearanceService appearance, MediaService media) {
        this.appearance = appearance;
        this.media = media;
    }

    /** {@code logoUrl}: a signed link that works for a while, or null for the built-in symbol. */
    public record View(String primaryColor, ButtonShape buttonShape, PageWidth pageWidth, ChapterLayout chapterLayout,
                       HomeLayout homeLayout, String logoKey, String logoUrl, boolean showName, String homeColor,
                       String homeColorEnd, HomeGradient homeGradient, int homeDarkness, int homeTint, int earlierStudents, int version) {
    }

    public record Input(
            @NotNull @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "use a colour like #176b61") String primaryColor,
            @NotNull ButtonShape buttonShape, @NotNull PageWidth pageWidth, @NotNull ChapterLayout chapterLayout,
            @NotNull HomeLayout homeLayout,
            @Pattern(regexp = "^[a-f0-9]{32}\\.(png|jpg)$", message = "isn't an uploaded image") String logoKey,
            @NotNull Boolean showName,
            @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "use a colour like #176b61") String homeColor,
            @Pattern(regexp = "^#[0-9a-fA-F]{6}$", message = "use a colour like #176b61") String homeColorEnd,
            HomeGradient homeGradient, @Min(0) @Max(60) Integer homeDarkness, @Min(0) @Max(12) Integer homeTint,
            @Min(0) @Max(100_000) Integer earlierStudents) {
    }

    @GetMapping("/api/appearance")
    public ResponseEntity<View> get() {
        return respond(appearance.get());
    }

    @PutMapping("/api/admin/catalog/appearance")
    @PreAuthorize("hasRole('ADMIN')")
    public ResponseEntity<View> update(@RequestHeader(value = "If-Match", required = false) String ifMatch,
                                       @Valid @RequestBody Input in) {
        return respond(appearance.update(CurrentUser.id(), new Appearance(in.primaryColor().toLowerCase(Locale.ROOT),
                in.buttonShape(), in.pageWidth(), in.chapterLayout(), in.homeLayout(), in.logoKey(), in.showName(),
                lower(in.homeColor()), lower(in.homeColorEnd()),
                in.homeGradient() == null ? HomeGradient.DIAGONAL : in.homeGradient(), orZero(in.homeDarkness()), orZero(in.homeTint()),
                orZero(in.earlierStudents()), Requests.ifMatchVersion(ifMatch))));
    }

    private static int orZero(Integer value) {
        return value == null ? 0 : value;
    }

    private static String lower(String color) {
        return color == null ? null : color.toLowerCase(Locale.ROOT);
    }

    private ResponseEntity<View> respond(Appearance a) {
        return ResponseEntity.ok().eTag(Integer.toString(a.version())).cacheControl(CacheControl.noCache())
                .body(new View(a.primaryColor(), a.buttonShape(), a.pageWidth(), a.chapterLayout(), a.homeLayout(),
                        a.logoKey(), media.signedUrl(a.logoKey()), a.showName(), a.homeColor(), a.homeColorEnd(),
                        a.homeGradient(), a.homeDarkness(), a.homeTint(), a.earlierStudents(), a.version()));
    }
}
