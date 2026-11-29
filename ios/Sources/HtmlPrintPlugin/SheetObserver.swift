import UIKit

/// The print sheet's delegate for one print: says when the sheet is fully up, so the overlay can go.
/// It has no paper chooser, because iOS asks any delegate that has one which paper to start on, and
/// a print without a `paper` option keeps iOS's own default.
class SheetObserver: NSObject, UIPrintInteractionControllerDelegate {
    private let presented: () -> Void

    init(presented: @escaping () -> Void) {
        self.presented = presented
    }

    @objc(printInteractionControllerDidPresentPrinterOptions:)
    func printInteractionControllerDidPresentPrinterOptions(_ printInteractionController: UIPrintInteractionController) {
        presented()
    }
}

/// Starts the sheet on the paper closest to `pageSize` (in points).
final class PaperSheetObserver: SheetObserver {
    private let pageSize: CGSize

    init(pageSize: CGSize, presented: @escaping () -> Void) {
        self.pageSize = pageSize
        super.init(presented: presented)
    }

    @objc(printInteractionController:choosePaper:)
    func printInteractionController(_ printInteractionController: UIPrintInteractionController,
                                    choosePaper paperList: [UIPrintPaper]) -> UIPrintPaper {
        UIPrintPaper.bestPaper(forPageSize: pageSize, withPapersFrom: paperList)
    }
}
