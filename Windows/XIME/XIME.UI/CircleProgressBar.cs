using System.Windows;
using System.Windows.Media;
using System.Windows.Controls;

namespace XIME.UI;

public class CircleProgressBar : Control
{
    public static readonly DependencyProperty ProgressProperty =
        DependencyProperty.Register(nameof(Progress), typeof(double), typeof(CircleProgressBar),
            new FrameworkPropertyMetadata(0.0, FrameworkPropertyMetadataOptions.AffectsRender | FrameworkPropertyMetadataOptions.BindsTwoWayByDefault));

    public static readonly DependencyProperty MaxProperty =
        DependencyProperty.Register(nameof(Max), typeof(double), typeof(CircleProgressBar),
            new FrameworkPropertyMetadata(100.0, FrameworkPropertyMetadataOptions.AffectsRender));

    public static readonly DependencyProperty StrokeThicknessProperty =
        DependencyProperty.Register(nameof(StrokeThickness), typeof(double), typeof(CircleProgressBar),
            new FrameworkPropertyMetadata(5.0, FrameworkPropertyMetadataOptions.AffectsRender));

    public double Progress { get => (double)GetValue(ProgressProperty); set => SetValue(ProgressProperty, value); }
    public double Max { get => (double)GetValue(MaxProperty); set => SetValue(MaxProperty, value); }
    public double StrokeThickness { get => (double)GetValue(StrokeThicknessProperty); set => SetValue(StrokeThicknessProperty, value); }

    static CircleProgressBar()
    {
        DefaultStyleKeyProperty.OverrideMetadata(typeof(CircleProgressBar), new FrameworkPropertyMetadata(typeof(CircleProgressBar)));
    }

    protected override void OnRender(DrawingContext dc)
    {
        base.OnRender(dc);

        double radius = (Math.Min(ActualWidth, ActualHeight) - StrokeThickness) / 2;
        Point center = new Point(ActualWidth / 2, ActualHeight / 2);
        double ratio = Max > 0 ? Progress / Max : 0;
        ratio = Math.Max(0, Math.Min(1, ratio));

        // Draw track
        dc.DrawEllipse(null, new Pen(new SolidColorBrush(Color.FromRgb(0x2E, 0x2E, 0x38)), StrokeThickness), center, radius, radius);

        // Draw progress arc
        if (ratio > 0)
        {
            double angle = ratio * 360;
            var startPoint = new Point(center.X, center.Y - radius);
            var endPoint = CalculateEndPoint(center, radius, angle);

            var pathGeometry = new PathGeometry();
            var pathFigure = new PathFigure { StartPoint = startPoint, IsClosed = false };
            pathFigure.Segments.Add(new ArcSegment(endPoint, new Size(radius, radius), 0, ratio > 0.5, SweepDirection.Clockwise, true));
            pathGeometry.Figures.Add(pathFigure);

            dc.DrawGeometry(null, new Pen(new SolidColorBrush(Color.FromRgb(0xFF, 0xC9, 0x4A)), StrokeThickness) { StartLineCap = PenLineCap.Round, EndLineCap = PenLineCap.Round }, pathGeometry);
        }
    }

    private Point CalculateEndPoint(Point center, double radius, double angle)
    {
        double angleRad = (angle - 90) * Math.PI / 180;
        return new Point(center.X + radius * Math.Cos(angleRad), center.Y + radius * Math.Sin(angleRad));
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
        Point center = new Point(ActualWidth / 2, ActualHeight / 2);
        double dx = p.X - center.X;
        double dy = p.Y - center.Y;
        double angle = Math.Atan2(dy, dx) * 180 / Math.PI + 90; // offset by 90 deg because top is 0
        if (angle < 0) angle += 360;
        double ratio = angle / 360;
        SetCurrentValue(ProgressProperty, ratio * Max);
    }
}
