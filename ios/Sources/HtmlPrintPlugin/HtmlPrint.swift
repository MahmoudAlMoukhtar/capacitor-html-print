import Foundation

@objc public class HtmlPrint: NSObject {
    @objc public func echo(_ value: String) -> String {
        print(value)
        return value
    }
}
