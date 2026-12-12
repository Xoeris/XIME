using System;
using System.Windows;
using System.Windows.Media;
using System.Windows.Controls;

namespace XIME.UI;

public class SegmentedProgressBar : Control
{
    public static readonly DependencyProperty ProgressProperty =
        DependencyProperty.Register(nameof(Progress), typeof(double), typeof(SegmentedProgressBar),
            new FrameworkPropertyMetadata(0.0, FrameworkPropertyMetadataOptions.AffectsRender | FrameworkPropertyMetadataOptions.BindsTwoWayByDefault));

    public static readonly DependencyProperty MaxProperty =
        DependencyProperty.Register(nameof(Max), typeof(double), typeof(SegmentedProgressBar),
            new FrameworkPropertyMetadata(100.0, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty ActiveColorProperty =
        DependencyProperty.Register(nameof(ActiveColor), typeof(Brush), typeof(SegmentedProgressBar),
            new FrameworkPropertyMetadata(new SolidColorBrush(Color.FromRgb(0xFF, 0xC9, 0x4A)), FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty InactiveColorProperty =
        DependencyProperty.Register(nameof(InactiveColor), typeof(Brush), typeof(SegmentedProgressBar),
            new FrameworkPropertyMetadata(new SolidColorBrush(Color.FromArgb(0x44, 0x88, 0x88, 0x99)), FrameworkPropertyMetadataOptions.AffectsRender));

    public double Progress { get => (double)GetValue(ProgressProperty); set => SetValue(ProgressProperty, value); }
    public double Max { get => (double)GetValue(MaxProperty); set => SetValue(MaxProperty, value); }
    public Brush ActiveColor { get => (Brush)GetValue(ActiveColorProperty); set => SetValue(ActiveColorProperty, value); }
    public Brush InactiveColor { get => (Brush)GetValue(InactiveColorProperty); set => SetValue(InactiveColorProperty, value); }

    static SegmentedProgressBar()
    {
        DefaultStyleKeyProperty.OverrideMetadata(typeof(SegmentedProgressBar), new FrameworkPropertyMetadata(typeof(SegmentedProgressBar)));
    }

    protected override void OnRender(DrawingContext dc)
    {
        base.OnRender(dc);
        if (ActualWidth < 10) return;

        double segmentWidth = 6;
        double gap = 3;
        int totalSegments = (int)(ActualWidth / (segmentWidth + gap));
        double ratio = Max > 0 ? Progress / Max : 0;
        int activeSegmentsCount = (int)(totalSegments * ratio);

        for (int i = 0; i < totalSegments; i++)
        {
            double x = i * (segmentWidth + gap);
            bool isActive = i < activeSegmentsCount;
            bool isThumb = i == activeSegmentsCount;

            double h = ActualHeight * 0.6;
            double y = (ActualHeight - h) / 2;

            if (isThumb)
            {
                h = ActualHeight; // Thumb is taller
                y = 0;
            }

            Brush brush = isActive || isThumb ? ActiveColor : InactiveColor;
            dc.DrawRoundedRectangle(brush, null, new Rect(x, y, segmentWidth, h), 2, 2);
        }
    }

    private bool _isDragging = false;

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
        }
    }

    private void UpdateProgress(Point p)
    {
        double ratio = p.X / ActualWidth;
        ratio = Math.Max(0, Math.Min(1, ratio));
        SetCurrentValue(ProgressProperty, ratio * Max);
    }
}
