using System.Globalization;
using Avalonia;
using Avalonia.Controls.Primitives;
using Avalonia.Input;
using Avalonia.Media;

namespace XIME.UI;

/// <summary>
/// XIME's segmented bar (style 2 of the Android LinearProgressBar) for Avalonia: a row of short rounded segments, lit up
/// to the value, the one at the value twice as tall, and optionally the value in words at the end. As a slider it
/// follows a click, a drag and the arrow keys.
/// </summary>
public class LinearProgressBar : RangeBase
{
    private const double SegmentWidth = 3, SegmentGap = 3, SegmentHeight = 8, IndicatorHeight = 16, TextSize = 10, TextGap = 12;

    public static readonly StyledProperty<bool> IsSeekableProperty =
        AvaloniaProperty.Register<LinearProgressBar, bool>(nameof(IsSeekable), true);
    public static readonly StyledProperty<double> StepProperty =
        AvaloniaProperty.Register<LinearProgressBar, double>(nameof(Step));
    public static readonly StyledProperty<IBrush> ProgressBrushProperty =
        AvaloniaProperty.Register<LinearProgressBar, IBrush>(nameof(ProgressBrush), new SolidColorBrush(Color.Parse("#FFD600")));
    public static readonly StyledProperty<IBrush> TrackBrushProperty =
        AvaloniaProperty.Register<LinearProgressBar, IBrush>(nameof(TrackBrush), new SolidColorBrush(Color.Parse("#33FFFFFF")));

    /// <summary>False shows progress only.</summary>
    public bool IsSeekable { get => GetValue(IsSeekableProperty); set => SetValue(IsSeekableProperty, value); }
    /// <summary>Values the slider stops on are this far apart; 0 allows any value.</summary>
    public double Step { get => GetValue(StepProperty); set => SetValue(StepProperty, value); }
    public IBrush ProgressBrush { get => GetValue(ProgressBrushProperty); set => SetValue(ProgressBrushProperty, value); }
    public IBrush TrackBrush { get => GetValue(TrackBrushProperty); set => SetValue(TrackBrushProperty, value); }

    private Func<double, string>? _format;
    /// <summary>Writes this text for the value at the end of the bar.</summary>
    public Func<double, string>? ValueFormat
    {
        get => _format;
        set { _format = value; InvalidateVisual(); }
    }

    private bool _dragging;

    static LinearProgressBar()
    {
        AffectsRender<LinearProgressBar>(ValueProperty, MinimumProperty, MaximumProperty, ProgressBrushProperty, TrackBrushProperty);
    }

    public LinearProgressBar()
    {
        Focusable = true;
    }

    private double Ratio => Maximum > Minimum ? Math.Clamp((Value - Minimum) / (Maximum - Minimum), 0, 1) : 0;

    private FormattedText Text(string text) =>
        new(text, CultureInfo.CurrentCulture, FlowDirection.LeftToRight, Typeface.Default, TextSize, ProgressBrush);

    /// <summary>Room kept for the widest text the ends of the range can show.</summary>
    private double TextRoom => _format is null ? 0
        : Math.Max(Text(_format(Minimum)).Width, Math.Max(Text(_format(Maximum)).Width, Text("100%").Width)) + TextGap;

    private double BarWidth => Math.Max(0, Bounds.Width - TextRoom);

    protected override Size MeasureOverride(Size availableSize) =>
        new(double.IsInfinity(availableSize.Width) ? 160 : 0, IndicatorHeight + 8);

    public override void Render(DrawingContext context)
    {
        // An invisible backing, so the gaps between segments take clicks too.
        context.FillRectangle(Brushes.Transparent, new Rect(Bounds.Size));
        var width = BarWidth;
        var count = Math.Max(1, (int)(width / (SegmentWidth + SegmentGap)));
        var segment = Math.Max(1, (width - (count - 1) * SegmentGap) / count);
        var at = (int)(Ratio * (count - 1));
        var middle = Bounds.Height / 2;
        for (var i = 0; i < count; i++)
        {
            var height = i == at ? IndicatorHeight : SegmentHeight;
            context.DrawRectangle(i <= at ? ProgressBrush : TrackBrush, null,
                new Rect(i * (segment + SegmentGap), middle - height / 2, segment, height), 1, 1);
        }
        if (_format is null) return;
        var text = Text(_format(Value));
        context.DrawText(text, new Point(Bounds.Width - text.Width, middle - text.Height / 2));
    }

    private void Set(double value)
    {
        if (Step > 0) value = Minimum + Math.Round((value - Minimum) / Step) * Step;
        Value = Math.Clamp(value, Minimum, Maximum);
    }

    private void SeekTo(double x) => Set(Minimum + Math.Clamp(x / Math.Max(1, BarWidth), 0, 1) * (Maximum - Minimum));

    protected override void OnPointerPressed(PointerPressedEventArgs e)
    {
        base.OnPointerPressed(e);
        if (!IsSeekable || !e.GetCurrentPoint(this).Properties.IsLeftButtonPressed) return;
        Focus();
        _dragging = true;
        e.Pointer.Capture(this);
        SeekTo(e.GetPosition(this).X);
        e.Handled = true;
    }

    protected override void OnPointerMoved(PointerEventArgs e)
    {
        base.OnPointerMoved(e);
        if (_dragging) SeekTo(e.GetPosition(this).X);
    }

    protected override void OnPointerReleased(PointerReleasedEventArgs e)
    {
        base.OnPointerReleased(e);
        if (!_dragging) return;
        _dragging = false;
        e.Pointer.Capture(null);
    }

    protected override void OnKeyDown(KeyEventArgs e)
    {
        base.OnKeyDown(e);
        if (!IsSeekable || e.Key is not (Key.Left or Key.Right)) return;
        var step = Step > 0 ? Step : (Maximum - Minimum) / 100;
        Set(Value + (e.Key == Key.Right ? step : -step));
        e.Handled = true;
    }
}
