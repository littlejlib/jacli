package fx;

@lombok.extern.java.Log
public class User {

    int f(Box b) {
        return b.getSize();
    }

    double g(Seg s) {
        log.info("x");
        return Seg.builder().text("a").build().starttime(1.5).starttime();
    }
}
