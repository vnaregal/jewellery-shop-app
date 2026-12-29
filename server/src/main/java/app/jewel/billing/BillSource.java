package app.jewel.billing;

import app.jewel.jobs.Job;
import app.jewel.signin.Principal;
import java.time.LocalDate;
import java.util.List;
import org.springframework.jdbc.core.simple.JdbcClient;

/** Gives billing what one type of job sells. Orders have one; repairs and ready-made sales get their own. */
public interface BillSource {

    /** The {@code type} of the jobs it knows. */
    String jobType();

    /**
     * What goes on a bill of this day, with the GST rates of that day. A price that differs from the saved one is saved
     * and counts from now on. Refuses with NOT_READY when the work is not finished. The job is locked.
     */
    List<BillItem> items(JdbcClient tx, Principal person, Job job, LocalDate day);
}
