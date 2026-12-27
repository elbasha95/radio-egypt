package com.mohamed.radio;
import org.junit.runner.JUnitCore;
import org.junit.runner.Request;
import org.junit.runner.Result;
import org.junit.runner.notification.Failure;
public class RunOne {
    public static void main(String[] args) {
        JUnitCore junit = new JUnitCore();
        boolean ok = true;
        for (String m : args) {
            System.out.println("RUN " + m);
            Result r = junit.run(Request.method(LaunchTest.class, m));
            System.out.println(m + " ran=" + r.getRunCount() + " failed=" + r.getFailureCount());
            for (Failure f : r.getFailures()) {
                System.out.println(f.toString());
                System.out.println(f.getTrace());
            }
            ok &= r.wasSuccessful();
        }
        System.exit(ok ? 0 : 1);
    }
}
