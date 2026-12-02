using System;
using System.Windows;
using System.Windows.Controls;
using System.Windows.Data;
using System.Windows.Media;
using System.Windows.Media.Effects;
using System.Windows.Shapes;

namespace XIME.UI;

public class GlassPanel : ContentControl
{
    private Border? _backgroundBorder;

    public static readonly DependencyProperty BlurRadiusProperty =
        DependencyProperty.Register("BlurRadius", typeof(double), typeof(GlassPanel), new PropertyMetadata(40.0, OnBlurRadiusChanged));

    public static readonly DependencyProperty TintColorProperty =
        DependencyProperty.Register("TintColor", typeof(Brush), typeof(GlassPanel), new PropertyMetadata(new SolidColorBrush(Color.FromArgb(0x40, 0x0A, 0x0A, 0x0F))));

    public static readonly DependencyProperty CornerRadiusProperty =
        DependencyProperty.Register("CornerRadius", typeof(CornerRadius), typeof(GlassPanel), new PropertyMetadata(new CornerRadius(0)));

    public double BlurRadius
    {
        get { return (double)GetValue(BlurRadiusProperty); }
        set { SetValue(BlurRadiusProperty, value); }
    }

    public Brush TintColor
    {
        get { return (Brush)GetValue(TintColorProperty); }
        set { SetValue(TintColorProperty, value); }
    }

    public CornerRadius CornerRadius
    {
        get { return (CornerRadius)GetValue(CornerRadiusProperty); }
        set { SetValue(CornerRadiusProperty, value); }
    }

    private static void OnBlurRadiusChanged(DependencyObject d, DependencyPropertyChangedEventArgs e)
    {
        // No longer needed, template creates the blur effect
    }

    public GlassPanel()
    {
        this.Loaded += GlassPanel_Loaded;
        this.LayoutUpdated += GlassPanel_LayoutUpdated;

        var factoryGrid = new FrameworkElementFactory(typeof(Grid));
        
        var factoryBg = new FrameworkElementFactory(typeof(Border));
        factoryBg.Name = "PART_Background";
        factoryBg.SetValue(Border.EffectProperty, new BlurEffect { Radius = BlurRadius, RenderingBias = RenderingBias.Performance });
        factoryBg.SetBinding(Border.EffectProperty, new Binding("BlurRadius") { Source = this, Converter = new BlurRadiusConverter() });
        factoryBg.SetBinding(Border.CornerRadiusProperty, new Binding("CornerRadius") { Source = this });
        
        var factoryTint = new FrameworkElementFactory(typeof(Border));
        factoryTint.SetBinding(Border.BackgroundProperty, new Binding("TintColor") { Source = this });
        factoryTint.SetBinding(Border.CornerRadiusProperty, new Binding("CornerRadius") { Source = this });
        
        var factoryContent = new FrameworkElementFactory(typeof(ContentPresenter));
        factoryContent.SetValue(ContentPresenter.HorizontalAlignmentProperty, HorizontalAlignment.Stretch);
        factoryContent.SetValue(ContentPresenter.VerticalAlignmentProperty, VerticalAlignment.Stretch);
        
        factoryGrid.AppendChild(factoryBg);
        factoryGrid.AppendChild(factoryTint);
        factoryGrid.AppendChild(factoryContent);
        
        this.Template = new ControlTemplate(typeof(GlassPanel)) { VisualTree = factoryGrid };
    }

    private class BlurRadiusConverter : IValueConverter
    {
        public object Convert(object value, Type targetType, object parameter, System.Globalization.CultureInfo culture)
        {
            return new BlurEffect { Radius = (double)value, RenderingBias = RenderingBias.Performance };
        }
        public object ConvertBack(object value, Type targetType, object parameter, System.Globalization.CultureInfo culture) => throw new NotImplementedException();
    }

    public override void OnApplyTemplate()
    {
        base.OnApplyTemplate();
        _backgroundBorder = GetTemplateChild("PART_Background") as Border;
    }

    private void GlassPanel_Loaded(object sender, RoutedEventArgs e)
    {
        var window = Window.GetWindow(this);
        if (window != null && _backgroundBorder != null)
        {
            if (VisualTreeHelper.GetChildrenCount(window) > 0)
            {
                var root = VisualTreeHelper.GetChild(window, 0) as Visual;
                if (root != null)
                {
                    _backgroundBorder.Background = new VisualBrush
                    {
                        Visual = root,
                        Stretch = Stretch.None,
                        AlignmentX = AlignmentX.Left,
                        AlignmentY = AlignmentY.Top,
                        ViewboxUnits = BrushMappingMode.Absolute,
                        Viewbox = new Rect(0, 0, 1, 1)
                    };
                }
            }
        }
    }
    
    private void GlassPanel_LayoutUpdated(object? sender, EventArgs e)
    {
        UpdateBrushViewbox();
    }

    private void UpdateBrushViewbox()
    {
        if (_backgroundBorder?.Background is VisualBrush visualBrush && visualBrush.Visual != null)
        {
            try
            {
                var transform = this.TransformToAncestor((Visual)visualBrush.Visual);
                var offset = transform.Transform(new Point(0, 0));
                visualBrush.Viewbox = new Rect(offset.X, offset.Y, this.ActualWidth, this.ActualHeight);
            }
            catch (InvalidOperationException) { }
        }
    }
}
