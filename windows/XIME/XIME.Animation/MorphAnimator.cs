using System;
using System.Collections.Generic;
using Avalonia;
using Avalonia.Controls;
using Avalonia.Media;
using Avalonia.Threading;

namespace XIME.Animation;

/// <summary>Screen edge for edge-anchored iOS spring morphs (docks and side dialogs).</summary>
public enum MorphEdge { Left, Right, Top, Bottom }

/// <summary>
/// Configuration for iOS-style spring + squeeze-and-bounce <see cref="MorphAnimator"/> transitions.
/// </summary>
public sealed class MorphOptions
{
    /// <summary>Used by every morph that is not given options. An application may replace it once at startup.</summary>
    public static MorphOptions Default { get; set; } = new();

    /// <summary>Spring response time on open in seconds (iOS Control Center ~0.36s).</summary>
    public double OpenResponseSeconds { get; init; } = 0.36;

    /// <summary>Spring damping ratio on open (&lt; 1.0 = underdamped iOS bounce; 0.76 gives a crisp, playful bounce).</summary>
    public double OpenDampingRatio { get; init; } = 0.76;

    /// <summary>Duration of the morph-close transition in seconds.</summary>
    public double CloseDurationSeconds { get; init; } = 0.22;

    /// <summary>Initial opacity when morphing open from the source control.</summary>
    public double StartOpacity { get; init; } = 0.20;

    /// <summary>Minimum scale clamp so tiny icons still morph cleanly.</summary>
    public double MinScale { get; init; } = 0.14;

    /// <summary>Squeeze/stretch intensity along the morph axis (0.0 = none, 0.06 = subtle iOS squash-and-stretch).</summary>
    public double SqueezeIntensity { get; init; } = 0.065;
}

/// <summary>
/// VSync-locked iOS-style Morph-to-Target animation engine for Avalonia System UI overlays.
/// Uses <see cref="TopLevel.RequestAnimationFrame"/> with an analytical underdamped spring
/// oscillator (like Apple's CASpringAnimation), subtle squash-and-stretch along the travel
/// axis, and smooth per-control interruption/reversal.
/// </summary>
public static class MorphAnimator
{
    private sealed class ActiveMorph
    {
        public bool Cancelled { get; set; }
        public bool IsClosing { get; init; }
        public Action? ExtraOnComplete { get; set; }
        public double CurrentScaleX { get; set; } = 1.0;
        public double CurrentScaleY { get; set; } = 1.0;
        public double CurrentTx { get; set; }
        public double CurrentTy { get; set; }
        public double CurrentOpacity { get; set; } = 1.0;
    }

    private static readonly Dictionary<Control, ActiveMorph> Active = new();
    private static readonly HashSet<Control> OpenEdgeTargets = new();
    private static readonly Dictionary<Control, Control?> LastSource = new();
    private static readonly Dictionary<Control, (double Sx, double Sy, double Tx, double Ty)> LastHome = new();
    private static readonly Dictionary<Control, ActiveSizeMorph> ActiveSizes = new();

    /// <summary>Returns true while <paramref name="target"/> has an active morph or size spring in flight.</summary>
    public static bool IsAnimating(Control target) => Active.ContainsKey(target) || ActiveSizes.ContainsKey(target);

    /// <summary>
    /// Optional hook invoked when a morph starts or completes (never per-frame, keeping the UI thread free of I/O).
    /// </summary>
    public static Action? OnMorphStateChanged { get; set; }

    /// <summary>Safely reads the current X translation whether RenderTransform is TranslateTransform or TransformGroup.</summary>
    public static double GetTranslateX(Control target)
    {
        if (target.RenderTransform is TranslateTransform tt) return tt.X;
        if (target.RenderTransform is TransformGroup tg)
        {
            foreach (var c in tg.Children)
                if (c is TranslateTransform t) return t.X;
        }
        return 0.0;
    }

    private sealed class ActiveSizeMorph
    {
        public bool Cancelled { get; set; }
    }

    /// <summary>
    /// Animates a control's <see cref="Layoutable.Width"/> and <see cref="Layoutable.Height"/>
    /// using VSync-locked iOS Dynamic Island spring physics with bounce and directional squeeze.
    /// Does not replace <see cref="Visual.RenderTransform"/>, so existing translate transforms stay safe.
    /// </summary>
    public static void MorphSize(
        Control target,
        double targetWidth,
        double targetHeight,
        Action? onComplete = null,
        MorphOptions? options = null)
    {
        options ??= MorphOptions.Default;

        if (ActiveSizes.TryGetValue(target, out var prev))
        {
            prev.Cancelled = true;
            ActiveSizes.Remove(target);
        }

        var fromW = !double.IsNaN(target.Width) && target.Width > 0 ? target.Width : target.Bounds.Width;
        var fromH = !double.IsNaN(target.Height) && target.Height > 0 ? target.Height : target.Bounds.Height;
        if (fromW <= 1) fromW = targetWidth;
        if (fromH <= 1) fromH = targetHeight;

        if (Math.Abs(fromW - targetWidth) < 0.5 && Math.Abs(fromH - targetHeight) < 0.5)
        {
            target.Width = targetWidth;
            target.Height = targetHeight;
            onComplete?.Invoke();
            return;
        }

        var state = new ActiveSizeMorph();
        ActiveSizes[target] = state;
        OnMorphStateChanged?.Invoke();

        var expanding = (targetWidth * targetHeight) >= (fromW * fromH);
        var response = expanding ? options.OpenResponseSeconds : Math.Max(0.24, options.OpenResponseSeconds * 0.82);
        var damping = expanding ? options.OpenDampingRatio : Math.Min(0.84, options.OpenDampingRatio + 0.06);
        var topLevel = TopLevel.GetTopLevel(target);
        TimeSpan? startTimestamp = null;

        void Step(TimeSpan now)
        {
            if (state.Cancelled)
                return;

            startTimestamp ??= now;
            var elapsed = Math.Max(0.0, (now - startTimestamp.Value).TotalSeconds);

            var omega0 = (2.0 * Math.PI) / Math.Max(0.08, response);
            var zeta = Math.Clamp(damping, 0.50, 0.96);
            var omegaD = omega0 * Math.Sqrt(1.0 - zeta * zeta);
            var decay = Math.Exp(-zeta * omega0 * elapsed);

            var progress = 1.0 - decay * (Math.Cos(omegaD * elapsed) + (zeta / Math.Sqrt(1.0 - zeta * zeta)) * Math.Sin(omegaD * elapsed));

            // iOS Dynamic Island jelly squeeze: expands width slightly ahead of height on open,
            // and squeezes slightly inward on collapse.
            var velEnv = Math.Sin(Math.Clamp(elapsed / (response * 0.72), 0.0, 1.0) * Math.PI) * decay;
            var squeeze = (expanding ? 1.0 : -0.75) * options.SqueezeIntensity * 0.75 * velEnv;

            var finished = elapsed >= response * 1.45 || (elapsed > 0.10 && decay < 0.0025);
            if (finished)
            {
                if (ActiveSizes.TryGetValue(target, out var cur) && ReferenceEquals(cur, state))
                    ActiveSizes.Remove(target);
                target.Width = targetWidth;
                target.Height = targetHeight;
                OnMorphStateChanged?.Invoke();
                onComplete?.Invoke();
                return;
            }

            var w = Lerp(fromW, targetWidth, progress) * (1.0 + squeeze);
            var h = Lerp(fromH, targetHeight, progress) * (1.0 - squeeze * 0.55);
            target.Width = Math.Max(24.0, w);
            target.Height = Math.Max(24.0, h);

            if (topLevel is not null)
                topLevel.RequestAnimationFrame(Step);
            else
                Dispatcher.UIThread.Post(() => Step(now + TimeSpan.FromMilliseconds(16)), DispatcherPriority.Render);
        }

        if (topLevel is not null)
            topLevel.RequestAnimationFrame(Step);
        else
            Dispatcher.UIThread.Post(() => Step(TimeSpan.Zero), DispatcherPriority.Render);
    }

    /// <summary>
    /// Shows <paramref name="target"/> and morphs it out of a screen <paramref name="edge"/>
    /// with iOS spring bounce and directional squeeze (ideal for docks and side dialogs).
    /// </summary>
    public static void MorphOpenFromEdge(Control target, MorphEdge edge, MorphOptions? options = null)
    {
        options ??= MorphOptions.Default;

        bool hadActive = Active.TryGetValue(target, out var prev);
        if (hadActive && !prev!.IsClosing)
            return;
        if (OpenEdgeTargets.Contains(target) && target.IsVisible)
            return;
        OpenEdgeTargets.Add(target);
        double interruptedSx = prev?.CurrentScaleX ?? 1.0;
        double interruptedSy = prev?.CurrentScaleY ?? 1.0;
        double interruptedTx = prev?.CurrentTx ?? 0.0;
        double interruptedTy = prev?.CurrentTy ?? 0.0;
        double interruptedOp = prev?.CurrentOpacity ?? options.StartOpacity;
        Cancel(target);

        bool wasVisible = target.IsVisible;
        target.Transitions = null;
        if (!hadActive)
            target.Opacity = 0.0;
        target.IsVisible = true;
        target.RenderTransformOrigin = RelativePoint.Center;
        var (scale, translate) = EnsureTransforms(target);

        // Callers often change margin, size or alignment just before opening; measure the resting bounds now.
        target.UpdateLayout();

        var home = ComputeEdgeStart(target, edge);
        LastHome[target] = home;

        double startSx, startSy, startTx, startTy, startOp;
        if (hadActive && wasVisible)
        {
            startSx = interruptedSx; startSy = interruptedSy;
            startTx = interruptedTx; startTy = interruptedTy;
            startOp = interruptedOp;
        }
        else
        {
            (startSx, startSy, startTx, startTy) = home;
            startOp = options.StartOpacity;
        }

        scale.ScaleX = startSx;
        scale.ScaleY = startSy;
        translate.X = startTx;
        translate.Y = startTy;
        target.Opacity = startOp;

        RunVSyncSpring(
            target, scale, translate,
            isClosing: false,
            fromSx: startSx, fromSy: startSy, fromTx: startTx, fromTy: startTy, fromOp: startOp,
            toSx: 1.0, toSy: 1.0, toTx: 0.0, toTy: 0.0, toOp: 1.0,
            options: options,
            onComplete: null);
    }

    /// <summary>
    /// Morphs <paramref name="target"/> back into its screen <paramref name="edge"/> and hides it
    /// (unless <paramref name="hideOnComplete"/> is false, for always-mounted top-edge pills).
    /// </summary>
    public static void MorphCloseToEdge(Control target, MorphEdge edge, Action? onComplete = null, MorphOptions? options = null, bool hideOnComplete = true)
    {
        options ??= MorphOptions.Default;
        OpenEdgeTargets.Remove(target);
        if (!target.IsVisible || (!hideOnComplete && target.Opacity < 0.02))
        {
            Cancel(target);
            onComplete?.Invoke();
            return;
        }

        double fromSx = 1.0, fromSy = 1.0, fromTx = 0.0, fromTy = 0.0, fromOp = target.Opacity;
        if (Active.TryGetValue(target, out var prev))
        {
            if (prev.IsClosing)
            {
                if (onComplete is not null)
                    prev.ExtraOnComplete += onComplete;
                return;
            }
            fromSx = prev.CurrentScaleX; fromSy = prev.CurrentScaleY;
            fromTx = prev.CurrentTx; fromTy = prev.CurrentTy;
            fromOp = prev.CurrentOpacity;
            prev.Cancelled = true;
            Active.Remove(target);
        }

        target.Transitions = null;
        target.RenderTransformOrigin = RelativePoint.Center;
        var (scale, translate) = EnsureTransforms(target);
        var (endSx, endSy, endTx, endTy) = LastHome.TryGetValue(target, out var home)
            ? home
            : ComputeEdgeStart(target, edge);

        RunVSyncSpring(
            target, scale, translate,
            isClosing: true,
            fromSx: fromSx, fromSy: fromSy, fromTx: fromTx, fromTy: fromTy, fromOp: fromOp,
            toSx: endSx, toSy: endSy, toTx: endTx, toTy: endTy, toOp: 0.0,
            options: options,
            onComplete: () =>
            {
                if (hideOnComplete)
                {
                    target.IsVisible = false;
                    scale.ScaleX = 1.0; scale.ScaleY = 1.0;
                    translate.X = 0.0; translate.Y = 0.0;
                    target.Opacity = 1.0;
                }
                else
                {
                    target.Opacity = 0.0;
                }
                onComplete?.Invoke();
            });
    }

    private static (double Sx, double Sy, double Tx, double Ty) ComputeEdgeStart(Control target, MorphEdge edge)
    {
        var w = target.Bounds.Width > 1 ? target.Bounds.Width : (!double.IsNaN(target.Width) && target.Width > 1 ? target.Width : 220.0);
        var h = target.Bounds.Height > 1 ? target.Bounds.Height : (!double.IsNaN(target.Height) && target.Height > 1 ? target.Height : 64.0);
        return edge switch
        {
            MorphEdge.Right  => (0.28, 0.52,  w * 0.58, 0.0),
            MorphEdge.Left   => (0.28, 0.52, -w * 0.58, 0.0),
            MorphEdge.Bottom => (0.55, 0.28, 0.0,  h * 0.65),
            _                => (0.55, 0.28, 0.0, -h * 0.65),
        };
    }

    /// <summary>Cancels any running morph on <paramref name="target"/>.</summary>
    public static void Cancel(Control target)
    {
        if (Active.TryGetValue(target, out var state))
        {
            state.Cancelled = true;
            Active.Remove(target);
        }
    }

    /// <summary>
    /// Shows <paramref name="target"/> and morphs it from an exact screen/root <paramref name="sourcePoint"/>
    /// (e.g. a clicked tray icon position) into <paramref name="target"/>'s resting bounds,
    /// caching that exact point so <see cref="MorphClose"/> reverses back into it.
    /// </summary>
    public static void MorphOpenFromPoint(Point sourcePoint, Control target, Visual? root = null, MorphOptions? options = null)
    {
        options ??= MorphOptions.Default;

        bool hadActive = Active.TryGetValue(target, out var prev);
        if (hadActive && !prev!.IsClosing)
            return;
        if (OpenEdgeTargets.Contains(target) && target.IsVisible)
            return;
        OpenEdgeTargets.Add(target);
        double interruptedSx = prev?.CurrentScaleX ?? 1.0;
        double interruptedSy = prev?.CurrentScaleY ?? 1.0;
        double interruptedTx = prev?.CurrentTx ?? 0.0;
        double interruptedTy = prev?.CurrentTy ?? 0.0;
        double interruptedOp = prev?.CurrentOpacity ?? options.StartOpacity;
        Cancel(target);

        bool wasVisible = target.IsVisible;
        LastSource[target] = null;
        target.Transitions = null;
        if (!hadActive)
            target.Opacity = 0.0;
        target.IsVisible = true;
        target.RenderTransformOrigin = RelativePoint.Center;
        var (scale, translate) = EnsureTransforms(target);

        target.UpdateLayout();
        root ??= TopLevel.GetTopLevel(target);

        var dstW = target.Bounds.Width > 1 ? target.Bounds.Width : 180.0;
        var dstH = target.Bounds.Height > 1 ? target.Bounds.Height : 120.0;

        scale.ScaleX = 1.0; scale.ScaleY = 1.0;
        translate.X = 0.0; translate.Y = 0.0;
        var dstOrigin = root is not null ? target.TranslatePoint(new Point(0, 0), root) : null;

        double homeTx = dstOrigin is { } o ? sourcePoint.X - (o.X + dstW * 0.5) : 0.0;
        double homeTy = dstOrigin is { } o2 ? sourcePoint.Y - (o2.Y + dstH * 0.5) : 0.0;
        double homeSx = Math.Clamp(32.0 / dstW, options.MinScale, 0.45);
        double homeSy = Math.Clamp(32.0 / dstH, options.MinScale, 0.45);
        LastHome[target] = (homeSx, homeSy, homeTx, homeTy);

        double startSx = hadActive && wasVisible ? interruptedSx : homeSx;
        double startSy = hadActive && wasVisible ? interruptedSy : homeSy;
        double startTx = hadActive && wasVisible ? interruptedTx : homeTx;
        double startTy = hadActive && wasVisible ? interruptedTy : homeTy;
        double startOp = hadActive && wasVisible ? interruptedOp : options.StartOpacity;

        scale.ScaleX = startSx; scale.ScaleY = startSy;
        translate.X = startTx; translate.Y = startTy;
        target.Opacity = startOp;

        RunVSyncSpring(
            target, scale, translate,
            isClosing: false,
            fromSx: startSx, fromSy: startSy, fromTx: startTx, fromTy: startTy, fromOp: startOp,
            toSx: 1.0, toSy: 1.0, toTx: 0.0, toTy: 0.0, toOp: 1.0,
            options: options,
            onComplete: null);
    }

    /// <summary>
    /// Shows <paramref name="target"/> and morphs it from <paramref name="source"/>'s
    /// on-screen bounds into <paramref name="target"/>'s resting layout bounds using
    /// VSync-locked iOS spring physics with subtle squeeze and bounce.
    /// </summary>
    public static void MorphOpen(Control? source, Control target, Visual? root = null, MorphOptions? options = null)
    {
        options ??= MorphOptions.Default;

        // Capture in-flight transform if interrupting a close or another open.
        bool hadActive = Active.TryGetValue(target, out var prev);
        if (hadActive && !prev!.IsClosing)
            return;
        if (OpenEdgeTargets.Contains(target) && target.IsVisible)
            return;
        OpenEdgeTargets.Add(target);
        double interruptedSx = prev?.CurrentScaleX ?? 1.0;
        double interruptedSy = prev?.CurrentScaleY ?? 1.0;
        double interruptedTx = prev?.CurrentTx ?? 0.0;
        double interruptedTy = prev?.CurrentTy ?? 0.0;
        double interruptedOp = prev?.CurrentOpacity ?? options.StartOpacity;
        Cancel(target);

        bool wasVisible = target.IsVisible;
        LastSource[target] = source;
        target.Transitions = null;
        if (!hadActive)
            target.Opacity = 0.0;
        target.IsVisible = true;
        target.RenderTransformOrigin = RelativePoint.Center;
        var (scale, translate) = EnsureTransforms(target);

        // Callers often change margin, size or alignment just before opening; measure the resting bounds now.
        target.UpdateLayout();

        double startSx, startSy, startTx, startTy, startOp;
        if (hadActive && wasVisible)
        {
            startSx = interruptedSx;
            startSy = interruptedSy;
            startTx = interruptedTx;
            startTy = interruptedTy;
            startOp = interruptedOp;
        }
        else
        {
            (startSx, startSy, startTx, startTy) = ComputeMorphStart(source, target, root, options.MinScale);
            LastHome[target] = (startSx, startSy, startTx, startTy);
            startOp = options.StartOpacity;
        }

        scale.ScaleX = startSx;
        scale.ScaleY = startSy;
        translate.X = startTx;
        translate.Y = startTy;
        target.Opacity = startOp;

        RunVSyncSpring(
            target, scale, translate,
            isClosing: false,
            fromSx: startSx, fromSy: startSy, fromTx: startTx, fromTy: startTy, fromOp: startOp,
            toSx: 1.0, toSy: 1.0, toTx: 0.0, toTy: 0.0, toOp: 1.0,
            options: options,
            onComplete: null);
    }

    /// <summary>
    /// Morphs <paramref name="target"/> smoothly back into <paramref name="source"/>'s bounds
    /// with a subtle anticipatory squeeze and hides it when finished.
    /// </summary>
    public static void MorphClose(Control target, Control? source, Visual? root = null, Action? onComplete = null, MorphOptions? options = null)
    {
        options ??= MorphOptions.Default;
        OpenEdgeTargets.Remove(target);

        if (!target.IsVisible)
        {
            Cancel(target);
            onComplete?.Invoke();
            return;
        }

        double fromSx = 1.0, fromSy = 1.0, fromTx = 0.0, fromTy = 0.0, fromOp = target.Opacity;
        if (Active.TryGetValue(target, out var prev))
        {
            if (prev.IsClosing)
            {
                if (onComplete is not null)
                    prev.ExtraOnComplete += onComplete;
                return;
            }
            fromSx = prev.CurrentScaleX;
            fromSy = prev.CurrentScaleY;
            fromTx = prev.CurrentTx;
            fromTy = prev.CurrentTy;
            fromOp = prev.CurrentOpacity;
            prev.Cancelled = true;
            Active.Remove(target);
        }

        if (source is null && LastSource.TryGetValue(target, out var remembered))
            source = remembered;

        target.Transitions = null;
        target.RenderTransformOrigin = RelativePoint.Center;
        var (scale, translate) = EnsureTransforms(target);
        var (endSx, endSy, endTx, endTy) = LastHome.TryGetValue(target, out var home)
            ? home
            : ComputeMorphStart(source, target, root, options.MinScale);

        RunVSyncSpring(
            target, scale, translate,
            isClosing: true,
            fromSx: fromSx, fromSy: fromSy, fromTx: fromTx, fromTy: fromTy, fromOp: fromOp,
            toSx: endSx, toSy: endSy, toTx: endTx, toTy: endTy, toOp: 0.0,
            options: options,
            onComplete: () =>
            {
                target.IsVisible = false;
                scale.ScaleX = 1.0;
                scale.ScaleY = 1.0;
                translate.X = 0.0;
                translate.Y = 0.0;
                target.Opacity = 1.0;
                onComplete?.Invoke();
            });
    }

    private static readonly HashSet<Control> VisibilityTracked = new();

    /// <summary>
    /// Forgets a target's open/animating state when something hides it directly (IsVisible = false)
    /// instead of through MorphClose; otherwise the next open returns early and the panel pops in unanimated.
    /// </summary>
    private static void TrackVisibility(Control target)
    {
        if (!VisibilityTracked.Add(target))
            return;
        target.PropertyChanged += (_, e) =>
        {
            if (e.Property != Visual.IsVisibleProperty || e.NewValue is not false)
                return;
            OpenEdgeTargets.Remove(target);
            if (Active.TryGetValue(target, out var state))
            {
                state.Cancelled = true;
                Active.Remove(target);
                // Leave it at rest so a later direct show is not stuck mid-morph.
                if (target.RenderTransform is TransformGroup group)
                    foreach (var child in group.Children)
                    {
                        if (child is ScaleTransform st) { st.ScaleX = 1.0; st.ScaleY = 1.0; }
                        else if (child is TranslateTransform tt) { tt.X = 0.0; tt.Y = 0.0; }
                    }
                target.Opacity = 1.0;
            }
        };
    }

    private static (ScaleTransform Scale, TranslateTransform Translate) EnsureTransforms(Control target)
    {
        TrackVisibility(target);
        if (target.RenderTransform is TransformGroup group)
        {
            ScaleTransform? s = null;
            TranslateTransform? t = null;
            foreach (var child in group.Children)
            {
                if (child is ScaleTransform st) s = st;
                else if (child is TranslateTransform tt) t = tt;
            }
            if (s is not null && t is not null)
                return (s, t);
        }

        var scale = new ScaleTransform(1.0, 1.0);
        var translate = new TranslateTransform(0.0, 0.0);
        var tg = new TransformGroup();
        tg.Children.Add(scale);
        tg.Children.Add(translate);
        target.RenderTransform = tg;
        return (scale, translate);
    }

    private static (double Sx, double Sy, double Tx, double Ty) ComputeMorphStart(
        Control? source, Control target, Visual? root, double minScale)
    {
        var dstW = target.Bounds.Width;
        var dstH = target.Bounds.Height;
        if (dstW <= 1 || dstH <= 1)
            return (0.85, 0.85, 0.0, 0.0);

        root ??= TopLevel.GetTopLevel(target);
        if (source is null || root is null || source.Bounds.Width <= 1 || source.Bounds.Height <= 1)
            return (0.86, 0.86, 0.0, -10.0);

        var srcOrigin = source.TranslatePoint(new Point(0, 0), root);

        // Temporarily reset target's RenderTransform to identity so TranslatePoint
        // returns target's exact resting layout position (unaffected by scale/translate).
        ScaleTransform? savedScale = null;
        TranslateTransform? savedTranslate = null;
        double oldSx = 1.0, oldSy = 1.0, oldTx = 0.0, oldTy = 0.0;
        if (target.RenderTransform is TransformGroup tg)
        {
            foreach (var c in tg.Children)
            {
                if (c is ScaleTransform st) { savedScale = st; oldSx = st.ScaleX; oldSy = st.ScaleY; st.ScaleX = 1.0; st.ScaleY = 1.0; }
                else if (c is TranslateTransform tt) { savedTranslate = tt; oldTx = tt.X; oldTy = tt.Y; tt.X = 0.0; tt.Y = 0.0; }
            }
        }
        else if (target.RenderTransform is TranslateTransform tt)
        {
            savedTranslate = tt; oldTx = tt.X; oldTy = tt.Y; tt.X = 0.0; tt.Y = 0.0;
        }

        var dstOrigin = target.TranslatePoint(new Point(0, 0), root);

        if (savedScale is not null) { savedScale.ScaleX = oldSx; savedScale.ScaleY = oldSy; }
        if (savedTranslate is not null) { savedTranslate.X = oldTx; savedTranslate.Y = oldTy; }

        if (srcOrigin is null || dstOrigin is null)
            return (0.86, 0.86, 0.0, -10.0);

        var srcCenterX = srcOrigin.Value.X + source.Bounds.Width * 0.5;
        var srcCenterY = srcOrigin.Value.Y + source.Bounds.Height * 0.5;
        var dstCenterX = dstOrigin.Value.X + dstW * 0.5;
        var dstCenterY = dstOrigin.Value.Y + dstH * 0.5;

        var sx = Math.Clamp(source.Bounds.Width / dstW, minScale, 0.90);
        var sy = Math.Clamp(source.Bounds.Height / dstH, minScale, 0.90);
        var tx = srcCenterX - dstCenterX;
        var ty = srcCenterY - dstCenterY;

        return (sx, sy, tx, ty);
    }

    private static void RunVSyncSpring(
        Control target,
        ScaleTransform scale,
        TranslateTransform translate,
        bool isClosing,
        double fromSx, double fromSy, double fromTx, double fromTy, double fromOp,
        double toSx, double toSy, double toTx, double toTy, double toOp,
        MorphOptions options,
        Action? onComplete)
    {
        var topLevel = TopLevel.GetTopLevel(target);
        var state = new ActiveMorph
        {
            IsClosing = isClosing,
            CurrentScaleX = fromSx,
            CurrentScaleY = fromSy,
            CurrentTx = fromTx,
            CurrentTy = fromTy,
            CurrentOpacity = fromOp
        };
        Active[target] = state;
        OnMorphStateChanged?.Invoke();

        // Determine dominant travel axis so squash-and-stretch follows the morph direction.
        var dx = Math.Abs(toTx - fromTx);
        var dy = Math.Abs(toTy - fromTy);
        var horizontalDominant = dx >= dy;

        TimeSpan? startTimestamp = null;

        void Step(TimeSpan now)
        {
            if (state.Cancelled)
                return;

            startTimestamp ??= now;
            var elapsed = Math.Max(0.0, (now - startTimestamp.Value).TotalSeconds);

            double progress;
            double opacityProgress;
            double squeeze;
            bool finished;

            if (!isClosing)
            {
                // Analytical underdamped spring (iOS CASpringAnimation feel).
                // Natural angular frequency omega0 = 2*pi / response.
                var omega0 = (2.0 * Math.PI) / Math.Max(0.08, options.OpenResponseSeconds);
                var zeta = Math.Clamp(options.OpenDampingRatio, 0.45, 0.98);
                var omegaD = omega0 * Math.Sqrt(1.0 - zeta * zeta);
                var decay = Math.Exp(-zeta * omega0 * elapsed);

                // Spring displacement from 0 -> 1 with natural overshoot & settle.
                progress = 1.0 - decay * (Math.Cos(omegaD * elapsed) + (zeta / Math.Sqrt(1.0 - zeta * zeta)) * Math.Sin(omegaD * elapsed));

                // Opacity ramps smoothly without bouncing.
                var opT = Math.Clamp(elapsed / (options.OpenResponseSeconds * 0.42), 0.0, 1.0);
                opacityProgress = 1.0 - Math.Pow(1.0 - opT, 3.0);

                // Organic squash-and-stretch: peaks during high-velocity launch, decays smoothly to 0.
                var velocityEnvelope = Math.Sin(Math.Clamp(elapsed / (options.OpenResponseSeconds * 0.75), 0.0, 1.0) * Math.PI) * decay;
                squeeze = options.SqueezeIntensity * velocityEnvelope;

                finished = elapsed >= options.OpenResponseSeconds * 1.45 || (elapsed > 0.12 && decay < 0.0025);
            }
            else
            {
                // Fast, silky iOS ease-in-out close with a tiny anticipatory squeeze.
                var t = Math.Clamp(elapsed / Math.Max(0.05, options.CloseDurationSeconds), 0.0, 1.0);
                progress = EaseInOutQuint(t);
                opacityProgress = Math.Pow(t, 0.85);
                squeeze = -options.SqueezeIntensity * 0.65 * Math.Sin(t * Math.PI);
                finished = t >= 1.0;
            }

            if (finished)
            {
                if (Active.TryGetValue(target, out var cur) && ReferenceEquals(cur, state))
                    Active.Remove(target);

                scale.ScaleX = toSx;
                scale.ScaleY = toSy;
                translate.X = toTx;
                translate.Y = toTy;
                target.Opacity = toOp;
                onComplete?.Invoke();
                state.ExtraOnComplete?.Invoke();
                OnMorphStateChanged?.Invoke();
                return;
            }

            var sx = Lerp(fromSx, toSx, progress);
            var sy = Lerp(fromSy, toSy, progress);
            if (horizontalDominant)
            {
                sx *= (1.0 + squeeze);
                sy *= (1.0 - squeeze * 0.65);
            }
            else
            {
                sy *= (1.0 + squeeze);
                sx *= (1.0 - squeeze * 0.65);
            }

            var tx = Lerp(fromTx, toTx, progress);
            var ty = Lerp(fromTy, toTy, progress);
            var op = Math.Clamp(Lerp(fromOp, toOp, opacityProgress), 0.0, 1.0);

            scale.ScaleX = Math.Max(0.05, sx);
            scale.ScaleY = Math.Max(0.05, sy);
            translate.X = tx;
            translate.Y = ty;
            target.Opacity = op;

            state.CurrentScaleX = scale.ScaleX;
            state.CurrentScaleY = scale.ScaleY;
            state.CurrentTx = tx;
            state.CurrentTy = ty;
            state.CurrentOpacity = op;

            if (topLevel is not null)
                topLevel.RequestAnimationFrame(Step);
            else
                Dispatcher.UIThread.Post(() => Step(now + TimeSpan.FromMilliseconds(16)), DispatcherPriority.Render);
        }

        if (topLevel is not null)
            topLevel.RequestAnimationFrame(Step);
        else
            Dispatcher.UIThread.Post(() => Step(TimeSpan.Zero), DispatcherPriority.Render);
    }

    private static double Lerp(double a, double b, double t) => a + (b - a) * t;

    private static double EaseInOutQuint(double t) =>
        t < 0.5 ? 16.0 * t * t * t * t * t : 1.0 - Math.Pow(-2.0 * t + 2.0, 5.0) / 2.0;
}
