package local.seransate;

public final class ProjectionRequestGateSmoke {
    private static int assertions;

    public static void main(String[] args) {
        ProjectionRequestGate requests = new ProjectionRequestGate();
        require(!requests.isTransitioning(), "An idle service can accept consent");
        long undelivered = requests.reserve();
        require(undelivered != 0 && requests.isTransitioning(), "Reservation starts the transition before delivery");
        require(requests.reserve() == 0, "A duplicate approved consent is not queued");
        require(requests.beginStop() == undelivered, "Stop invalidates the queued service delivery");
        require(!requests.claim(undelivered), "A revoked service delivery cannot consume the consent token");
        require(requests.discardUnclaimed(undelivered), "Releasing a never-delivered request needs no cleanup callback");
        require(!requests.isTransitioning(), "Revocation without a service clears the transition");

        long starting = requests.reserve();
        require(starting != undelivered && !requests.claim(undelivered), "An old delivery cannot claim a new reservation");
        require(requests.claim(starting) && requests.isStarting(starting), "The matching foreground service can initialize");
        require(!requests.claim(starting), "A duplicate delivery cannot start a second worker");
        require(requests.beginStop() == starting, "Revocation covers the initialization worker");
        require(!requests.activate(starting), "Worker completion after revocation cannot publish an active session");
        require(!requests.discardUnclaimed(starting) && requests.reserve() == 0,
                "A claimed start must finish releasing its resources before another reservation");
        require(requests.finishCleanup(starting), "The service can finish cleanup after revoking a start");

        long active = requests.reserve();
        require(requests.claim(active) && requests.activate(active), "A valid initialization publishes the active session");
        require(!requests.isTransitioning() && requests.reserve() == 0, "An active session is stable and remains single-flight");
        requests.beginStop(starting);
        require(requests.phase() == ProjectionRequestGate.Phase.ACTIVE, "A stop from an older notification cannot stop the current request");
        require(!requests.finishCleanup(starting), "A repeated cleanup cannot change an active request");
        requests.beginStop(active);
        require(requests.isTransitioning() && requests.reserve() == 0, "System and manual stop block new consent until cleanup");
        require(!requests.finishCleanup(starting), "An old cleanup cannot release a new request");
        require(requests.finishCleanup(active) && !requests.isTransitioning(), "Completing cleanup reopens the authorization path");

        long workerFailure = requests.reserve();
        require(requests.claim(workerFailure), "A request can initialize again after stopping");
        requests.beginStop(workerFailure);
        require(!requests.activate(workerFailure) && requests.reserve() == 0,
                "Initialization failure cannot publish a session or free the gate before cleanup");
        require(requests.finishCleanup(workerFailure), "Initialization failure allows retry after cleanup");

        long foregroundFailure = requests.reserve();
        require(requests.discardUnclaimed(foregroundFailure), "Synchronous foreground start failure frees its reservation");
        require(!requests.isTransitioning() && requests.beginStop() == 0, "A failed startup leaves no stale stop or pending state");
        System.out.println("ProjectionRequestGate: " + assertions + " assertions passed.");
    }

    private static void require(boolean predicate, String description) {
        if (!predicate) throw new AssertionError(description);
        assertions++;
    }
}
