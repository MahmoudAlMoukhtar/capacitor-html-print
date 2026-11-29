import ImageIO
import UIKit

/// Covers the app while the content loads: the loader image (or a spinner) on a backdrop. It takes
/// every tap from the start and fades in after a short delay, so a fast print never flashes it.
final class PrintOverlay {
    /// The last decoded loader image, kept for the next print.
    private static var cache: (path: String, image: UIImage)?

    private let view: UIView

    private init(view: UIView) {
        self.view = view
    }

    static func show(in host: UIView, settings: PrintSettings) -> PrintOverlay {
        let overlay = UIView(frame: host.bounds)
        overlay.autoresizingMask = [.flexibleWidth, .flexibleHeight]
        overlay.backgroundColor = .clear

        let indicator: UIView
        if let path = settings.loaderImage, let image = loadImage(path) {
            let imageView = UIImageView(image: image)
            imageView.frame = CGRect(x: 0, y: 0, width: settings.loaderSize, height: settings.loaderSize)
            imageView.contentMode = .scaleAspectFit
            indicator = imageView
        } else {
            let spinner = UIActivityIndicatorView(style: .large)
            spinner.color = .white
            spinner.startAnimating()
            indicator = spinner
        }
        indicator.alpha = 0
        indicator.center = CGPoint(x: overlay.bounds.midX, y: overlay.bounds.midY)
        indicator.autoresizingMask = [.flexibleLeftMargin, .flexibleRightMargin, .flexibleTopMargin, .flexibleBottomMargin]
        overlay.addSubview(indicator)
        host.addSubview(overlay)

        let color = settings.backdropColor
        let backdrop = UIColor(red: CGFloat(color.red), green: CGFloat(color.green), blue: CGFloat(color.blue), alpha: CGFloat(color.alpha))
        UIView.animate(withDuration: 0.2, delay: 0.3, options: [], animations: {
            overlay.backgroundColor = backdrop
            indicator.alpha = 1
        })
        return PrintOverlay(view: overlay)
    }

    func hide() {
        view.removeFromSuperview()
    }

    /// The image from the web assets, which Capacitor ships in the bundle's public folder. An
    /// animated GIF keeps all its frames. Nil when the file cannot be read.
    private static func loadImage(_ path: String) -> UIImage? {
        if let cached = cache, cached.path == path {
            return cached.image
        }
        guard let url = Bundle.main.url(forResource: "public", withExtension: nil)?.appendingPathComponent(path),
              let source = CGImageSourceCreateWithURL(url as CFURL, nil) else {
            return nil
        }
        var frames: [UIImage] = []
        var duration: TimeInterval = 0
        for index in 0..<CGImageSourceGetCount(source) {
            guard let frame = CGImageSourceCreateImageAtIndex(source, index, nil) else {
                continue
            }
            frames.append(UIImage(cgImage: frame))
            let properties = CGImageSourceCopyPropertiesAtIndex(source, index, nil) as? [CFString: Any]
            let gif = properties?[kCGImagePropertyGIFDictionary] as? [CFString: Any]
            let delay = (gif?[kCGImagePropertyGIFUnclampedDelayTime] as? Double)
                ?? (gif?[kCGImagePropertyGIFDelayTime] as? Double) ?? 0
            // Browsers play a frame with no delay, or one this short, for 0.1 s.
            duration += delay < 0.011 ? 0.1 : delay
        }
        let image = frames.count > 1 ? UIImage.animatedImage(with: frames, duration: duration) : frames.first
        if let image = image {
            cache = (path, image)
        }
        return image
    }
}
