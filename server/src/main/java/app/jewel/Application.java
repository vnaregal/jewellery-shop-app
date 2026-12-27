package app.jewel;

import java.util.TimeZone;
import org.springframework.boot.SpringApplication;
import org.springframework.boot.autoconfigure.SpringBootApplication;
import org.springframework.context.ConfigurableApplicationContext;

@SpringBootApplication
public class Application {

    public static void main(String[] args) {
        start(args);
    }

    static ConfigurableApplicationContext start(String... args) {
        // Shop days use each shop's own zone. UTC here also avoids Windows' "Asia/Calcutta", which PostgreSQL 18 refuses.
        TimeZone.setDefault(TimeZone.getTimeZone("UTC"));
        return SpringApplication.run(Application.class, args);
    }
}
