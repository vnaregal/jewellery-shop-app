package app.jewel.web;

import app.jewel.shared.access.Open;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
class AppInfoController {

    record AppInfo(String minVersion) {
    }

    private final AppInfo info;

    AppInfoController(@Value("${jewel.min-app-version}") String minVersion) {
        this.info = new AppInfo(minVersion);
    }

    /** Read when the app starts: a version below the lowest supported one shows only an update page. */
    @Open
    @GetMapping("/api/v1/app-info")
    AppInfo appInfo() {
        return info;
    }
}
