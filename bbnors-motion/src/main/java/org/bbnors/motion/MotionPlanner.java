package org.bbnors.motion;

import org.bbnors.core.geom.Rect;
import org.bbnors.core.geom.Vec2;
import org.bbnors.core.random.Rng;
import org.bbnors.motion.gen.PathGenerators;
import org.bbnors.motion.path.Path;
import org.bbnors.motion.timing.BetaLaw;
import org.bbnors.motion.timing.TimingLaw;

import java.util.List;

/**
 * The trajectory generation engine: turns (current position, target, profile) into a
 * deterministic {@link Motion}. All randomness is drawn here from the supplied {@link Rng}.
 *
 * <p>Pipeline:
 * <ol>
 *   <li><b>Aim point</b>: {@link EndpointModel} picks a pixel inside the target.</li>
 *   <li><b>Duration</b>: Fitts' law on (distance, target min side), multiplied by a log-normal
 *       factor ({@code durationJitter}), clamped to the profile's [min, max].</li>
 *   <li><b>Overshoot</b> (optional, distance ≥ {@code overshootMinDistance}): the primary movement
 *       aims past the target along the approach direction; after {@code correctionPause} a short
 *       corrective sub-movement (its own Fitts duration) lands on the aim point.</li>
 *   <li><b>Geometry</b>: the profile's path generator.</li>
 *   <li><b>Timing</b>: the profile's timing law.</li>
 * </ol>
 * The final position of every planned motion is exactly the aim point, which always lies inside
 * the target.
 */
public final class MotionPlanner {

    /** Below this distance (px) a movement is considered a no-op. */
    public static final double MIN_DISTANCE = 0.5;

    /** Reference distance for endpoint-spread scaling (px). */
    private static final double ENDPOINT_REF_DIST = 300.0;

    public Motion plan(MovementProfile p, Vec2 from, Rect target, Rng rng) {
        double dist = from.distance(target.center());
        // P1-4: Scale endpoint spread with sqrt(distance) — longer movements land less precisely.
        double spreadScale = dist > 0 ? Math.sqrt(Math.max(dist, 10) / ENDPOINT_REF_DIST) : 1;
        spreadScale = clamp(spreadScale, 0.5, 1.8);
        double effSpread = p.endpointSpread() * spreadScale;
        Vec2 aim = EndpointModel.pick(target, effSpread, rng);
        return planTo(p, from, aim, Math.max(1, target.minSide()), rng);
    }

    /** Plans to an exact point, using {@code targetWidth} for the Fitts difficulty. */
    public Motion planTo(MovementProfile p, Vec2 from, Vec2 aim, double targetWidth, Rng rng) {
        double dist = from.distance(aim);
        if (dist < MIN_DISTANCE) {
            return Motion.stationary(aim);
        }
        double id = Fitts.indexOfDifficulty(dist, targetWidth);
        double duration = duration(p, dist, targetWidth, id, rng);
        // P1-3: Per-movement timing law perturbation for Beta profiles.
        // Adds natural inter-trial variability — each movement has a slightly different velocity shape.
        TimingLaw law = perturbedLaw(p, rng);
        boolean overshoot = p.overshootChance() > 0 && dist >= p.overshootMinDistance()
                && p.overshootFraction() > 0 && rng.chance(p.overshootChance());
        if (!overshoot) {
            return new PathMotion(geometry(p, from, aim, duration, rng), law, duration);
        }
        Vec2 dir = aim.sub(from).normalized();
        double over = dist * p.overshootFraction() * rng.uniform(0.6, 1.4);
        Vec2 lateral = dir.perpendicular().scale(rng.gaussian() * over * 0.35);
        Vec2 overshootPoint = aim.add(dir.scale(over)).add(lateral);
        double primaryDist = from.distance(overshootPoint);
        double primaryId = Fitts.indexOfDifficulty(primaryDist, targetWidth * 2);
        double primaryDuration = duration(p, primaryDist, targetWidth * 2, primaryId, rng);
        Motion primary = new PathMotion(geometry(p, from, overshootPoint, primaryDuration, rng), law, primaryDuration);
        double corrDist = overshootPoint.distance(aim);
        double corrDuration = clamp(Fitts.movementTime(p.fittsA() * 0.6, p.fittsB(), corrDist, targetWidth), p.minDuration(), p.maxDuration());
        // Corrections are short and nearly straight: low curvature, same timing law.
        Path corrPath = PathGenerators.bezier(overshootPoint, aim, 3, p.curvature() * 0.3, p.jitter() * 0.5, rng);
        Motion correction = new PathMotion(corrPath, law, corrDuration);
        double pause = p.correctionPause() * rng.logNormal(1, 0.25);
        return new SequenceMotion(List.of(primary, correction), List.of(pause));
    }

    /**
     * P1-1: ID-dependent duration variability. Higher-ID (harder) movements get more variable
     * durations, matching human motor-control data where precision-demanding tasks show greater
     * inter-trial variance.
     */
    private static double duration(MovementProfile p, double dist, double width, double id, Rng rng) {
        double base = Fitts.movementTime(p.fittsA(), p.fittsB(), dist, width);
        if (p.durationJitter() <= 0) {
            return clamp(base, p.minDuration(), p.maxDuration());
        }
        // Scale jitter with ID: easy movements (ID~2) get ~90% of base jitter,
        // hard movements (ID~5) get ~130%.
        double effJitter = p.durationJitter() * (0.8 + 0.1 * id);
        double jittered = base * rng.logNormal(1, effJitter);
        return clamp(jittered, p.minDuration(), p.maxDuration());
    }

    /**
     * Number of pre-computed perturbed timing laws cached per profile. These are built once per
     * MotionPlanner and reused, so the expensive BetaLaw tabulation doesn't happen on every plan().
     */
    private static final int PERTURBED_CACHE_SIZE = 16;

    /** Lazily-populated cache of perturbed timing laws, keyed by profile name. */
    private final java.util.concurrent.ConcurrentHashMap<String, TimingLaw[]>
            perturbedCache = new java.util.concurrent.ConcurrentHashMap<>();

    /**
     * P1-3: Per-movement timing law perturbation. For Beta profiles, selects from a small pool
     * of pre-computed variant laws so velocity profiles aren't identical across movements.
     * Non-Beta profiles are returned unchanged (they have no tunable shape parameters).
     */
    private TimingLaw perturbedLaw(MovementProfile p, Rng rng) {
        if (p.law() != MovementProfile.LawKind.BETA) {
            return p.timingLaw();
        }
        TimingLaw[] pool = perturbedCache.computeIfAbsent(p.name(), k -> buildPerturbedPool(p));
        return pool[rng.nextInt(pool.length)];
    }

    private static TimingLaw[] buildPerturbedPool(MovementProfile p) {
        TimingLaw[] pool = new TimingLaw[PERTURBED_CACHE_SIZE];
        // Deterministic seed derived from profile name so the pool is reproducible
        Rng poolRng = new Rng(p.name().hashCode() * 31L + 7);
        for (int i = 0; i < PERTURBED_CACHE_SIZE; i++) {
            double effPeak = p.peak() + poolRng.gaussian() * 0.03;
            double effSharpness = p.sharpness() + poolRng.gaussian() * 0.8;
            effPeak = clamp(effPeak, 0.15, 0.55);
            effSharpness = clamp(effSharpness, 4, 40);
            double a = 1 + effPeak * (effSharpness - 2);
            double b = effSharpness - a;
            if (a >= 2 && b >= 2) {
                pool[i] = BetaLaw.fromPeak(effPeak, effSharpness);
            } else {
                pool[i] = p.timingLaw();
            }
        }
        return pool;
    }

    /** Reference speed for curvature scaling (px/s). */
    private static final double CURVATURE_REF_SPEED = 800.0;

    /**
     * P2-2: Speed-dependent curvature. Humans produce straighter paths at higher speeds and more
     * curved paths at lower speeds. Fast ballistic movements are constrained by inertia to be
     * straighter; slow precision movements allow more curvature.
     */
    private static Path geometry(MovementProfile p, Vec2 from, Vec2 to, double duration, Rng rng) {
        double dist = from.distance(to);
        double speed = duration > 0 ? dist / duration : CURVATURE_REF_SPEED;
        // Scale curvature inversely with speed^0.3 — a mild scaling.
        // At 800 px/s the multiplier is 1; at 1600 px/s it's ~0.81; at 400 px/s it's ~1.23.
        double cScale = Math.pow(CURVATURE_REF_SPEED / Math.max(speed, 100), 0.3);
        cScale = clamp(cScale, 0.6, 1.5);
        double effCurv = p.curvature() * cScale;
        return switch (p.path()) {
            case LINEAR -> PathGenerators.linear(from, to);
            case BEZIER -> PathGenerators.bezier(from, to, p.bezierDegree(), effCurv, p.jitter(), rng);
            case CATMULL_ROM -> PathGenerators.catmullRom(from, to, p.waypoints(), effCurv, p.jitter(), rng);
            case WIND -> PathGenerators.wind(from, to, effCurv, rng);
        };
    }

    private static double clamp(double v, double lo, double hi) {
        return Math.max(lo, Math.min(hi, v));
    }
}
