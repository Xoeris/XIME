using System.Windows;
using System.Windows.Media;
using System.Windows.Controls;

namespace XIME.UI;

public class LinearTrackBar : Control
{
    public static readonly DependencyProperty ProgressProperty =
        DependencyProperty.Register(nameof(Progress), typeof(double), typeof(LinearTrackBar),
            new FrameworkPropertyMetadata(0.0, FrameworkPropertyMetadataOptions.AffectsRender | FrameworkPropertyMetadataOptions.BindsTwoWayByDefault));

    public static readonly DependencyProperty MaxProperty =
        DependencyProperty.Register(nameof(Max), typeof(double), typeof(LinearTrackBar),
            new FrameworkPropertyMetadata(100.0, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty ProgressColorProperty =
        DependencyProperty.Register(nameof(ProgressColor), typeof(Brush), typeof(LinearTrackBar),
            new FrameworkPropertyMetadata(new SolidColorBrush(Color.FromRgb(0xFF, 0xC9, 0x4A)), FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty TrackColorProperty =
        DependencyProperty.Register(nameof(TrackColor), typeof(Brush), typeof(LinearTrackBar),
            new FrameworkPropertyMetadata(new SolidColorBrush(Color.FromRgb(0x1E, 0x1E, 0x26)), FrameworkPropertyMetadataOptions.AffectsRender));

    public double Progress { get => (double)GetValue(ProgressProperty); set => SetValue(ProgressProperty, value); }
    public double Max { get => (double)GetValue(MaxProperty); set => SetValue(MaxProperty, value); }
    public Brush ProgressColor { get => (Brush)GetValue(ProgressColorProperty); set => SetValue(ProgressColorProperty, value); }
    public Brush TrackColor { get => (Brush)GetValue(TrackColorProperty); set => SetValue(TrackColorProperty, value); }

    static LinearTrackBar()
    {
        DefaultStyleKeyProperty.OverrideMetadata(typeof(LinearTrackBar), new FrameworkPropertyMetadata(typeof(LinearTrackBar)));
    }

    protected override void OnRender(DrawingContext dc)
    {
        base.OnRender(dc);

        double radius = ActualHeight / 2;
        double ratio = Max > 0 ? Progress / Max : 0;
        ratio = Math.Max(0, Math.Min(1, ratio));

        // Draw track with high-fidelity glow
        dc.DrawRoundedRectangle(TrackColor, null, new Rect(0, 0, ActualWidth, ActualHeight), radius, radius);

        // Draw progress
        if (ratio > 0)
        {
            double progressWidth = ActualWidth * ratio;

            // Draw main progress
            dc.DrawRoundedRectangle(ProgressColor, null, new Rect(0, 0, progressWidth, ActualHeight), radius, radius);

            // Draw thumb glow point
            if (ratio < 1)
            {
                dc.DrawEllipse(Brushes.White, null, new Point(progressWidth, ActualHeight / 2), radius * 0.8, radius * 0.8);
            }
        }
    }

    private bool _isDragging = false;
    public event Action<double>? SeekRequested;

    protected override void OnMouseLeftButtonDown(System.Windows.Input.MouseButtonEventArgs e)
    {
        base.OnMouseLeftButtonDown(e);
        _isDragging = true;
        CaptureMouse();
        UpdateProgress(e.GetPosition(this));
    }

    protected override void OnMouseMove(System.Windows.Input.MouseEventArgs e)
    {
        base.OnMouseMove(e);
        if (_isDragging)
        {
            UpdateProgress(e.GetPosition(this));
        }
    }

    protected override void OnMouseLeftButtonUp(System.Windows.Input.MouseButtonEventArgs e)
    {
        base.OnMouseLeftButtonUp(e);
        if (_isDragging)
        {
            _isDragging = false;
            ReleaseMouseCapture();
            UpdateProgress(e.GetPosition(this));
            SeekRequested?.Invoke(Progress);
        }
    }

    private void UpdateProgress(Point p)
    {
        double ratio = p.X / ActualWidth;
        ratio = Math.Max(0, Math.Min(1, ratio));
        SetCurrentValue(ProgressProperty, ratio * Max);
    }
}
