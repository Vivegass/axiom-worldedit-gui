package dev.axiomwegui.we;

import com.sk89q.worldedit.LocalSession;
import com.sk89q.worldedit.session.request.Request;
import com.sk89q.worldedit.world.World;

/**
 * Binds a WorldEdit Request (session + world) around a tool action, the way WorldEdit's own command
 * dispatcher does. WorldEdit 7.4.3+ (MC 26.x) keeps the current request in a {@code ScopedValue}:
 * {@code Request.request()} throws "ScopedValue not bound" when nothing is bound, and it never creates
 * a request of its own — the scope must come from {@code runWithRequest} (the call WorldEdit Tools
 * 0.3.0 used on 26.3, verified in-game). Older lines (7.2.15-7.4.2, MC 1.20.1-1.21.11) keep the
 * request in a plain {@code ThreadLocal} that auto-creates on first access, so the manual
 * request/reset pattern works there and {@code runWithRequest} does not exist.
 */
public final class WeRequest {
    private WeRequest() {
    }

    /** Runs {@code action} with {@code session}/{@code world} as the current WorldEdit request. */
    public static void withRequest(LocalSession session, World world, Runnable action) {
        //? if >=26.1 {
        Request.runWithRequest(() -> {
            Request request = Request.request();
            request.setSession(session);
            request.setWorld(world);
            action.run();
        });
        //?} else {
        //Request request = Request.request();
        //request.setSession(session);
        //request.setWorld(world);
        //try {
        //    action.run();
        //} finally {
        //    Request.reset();
        //}
        //?}
    }
}
