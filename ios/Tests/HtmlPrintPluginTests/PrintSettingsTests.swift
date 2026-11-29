import XCTest
@testable import HtmlPrintPlugin

/// Mirrors android/src/test/.../PrintSettingsTest.java, so both platforms enforce the same rules.
final class PrintSettingsTests: XCTestCase {
    private func rejection(_ options: [String: Any], file: StaticString = #filePath, line: UInt = #line) -> String? {
        do {
            _ = try PrintSettings.parse(options)
            XCTFail("expected a rejection", file: file, line: line)
            return nil
        } catch {
            return (error as? InvalidOptionError)?.message
        }
    }

    func testDefaultsApplyWhenNothingIsPassed() throws {
        let settings = try PrintSettings.parse([:])
        XCTAssertNil(settings.jobName)
        XCTAssertNil(settings.paper)
        XCTAssertEqual(settings.timeoutMs, 30_000)
        XCTAssertTrue(settings.showLoader)
        XCTAssertNil(settings.loaderImage)
        XCTAssertEqual(settings.loaderSize, 96)
        XCTAssertEqual(settings.backdropColor, PrintSettings.Color(red: 0, green: 0, blue: 0, alpha: 0x4D / 255.0))
        XCTAssertNil(settings.prepareScript)
        XCTAssertFalse(settings.upgradeInsecureImages)
        XCTAssertEqual(settings.imageTimeoutMs, 10_000)
        XCTAssertTrue(settings.rejectEmptyPage)
    }

    func testReadsEveryOption() throws {
        let settings = try PrintSettings.parse([
            "jobName": "Receipt 42",
            "paper": "letter",
            "timeout": 12_500,
            "loader": ["image": "/assets/spin.gif", "size": 48.4, "backdropColor": "#FFFFFF80"] as [String: Any],
            "prepareScript": "await ready;",
            "upgradeInsecureImages": true,
            "imageTimeout": 0,
            "rejectEmptyPage": false
        ])
        XCTAssertEqual(settings.jobName, "Receipt 42")
        XCTAssertEqual(settings.paper, .letter)
        XCTAssertEqual(settings.timeoutMs, 12_500)
        XCTAssertEqual(settings.loaderImage, "assets/spin.gif")
        XCTAssertEqual(settings.loaderSize, 48)
        XCTAssertEqual(settings.backdropColor, PrintSettings.Color(red: 1, green: 1, blue: 1, alpha: 0x80 / 255.0))
        XCTAssertEqual(settings.prepareScript, "await ready;")
        XCTAssertTrue(settings.upgradeInsecureImages)
        XCTAssertEqual(settings.imageTimeoutMs, 0)
        XCTAssertFalse(settings.rejectEmptyPage)
    }

    func testBlankJobNameFallsBackToTheDefault() throws {
        XCTAssertNil(try PrintSettings.parse(["jobName": "   "]).jobName)
    }

    func testLoaderFalseHidesTheOverlayAndTrueKeepsTheDefault() throws {
        XCTAssertFalse(try PrintSettings.parse(["loader": false]).showLoader)
        XCTAssertTrue(try PrintSettings.parse(["loader": true]).showLoader)
    }

    func testPaperIsCaseSensitive() {
        XCTAssertEqual(rejection(["paper": "A4"]), "paper must be 'a4' or 'letter'")
        XCTAssertEqual(rejection(["paper": "legal"]), "paper must be 'a4' or 'letter'")
    }

    func testTimeoutsMustBeInRange() {
        XCTAssertEqual(rejection(["timeout": 0]), "timeout must be a positive number")
        XCTAssertEqual(rejection(["timeout": -5]), "timeout must be a positive number")
        XCTAssertEqual(rejection(["imageTimeout": -1]), "imageTimeout must be zero or a positive number")
    }

    func testWrongTypesNameTheOption() {
        XCTAssertEqual(rejection(["jobName": 7]), "jobName must be a string")
        XCTAssertEqual(rejection(["timeout": "30s"]), "timeout must be a number")
        XCTAssertEqual(rejection(["timeout": true]), "timeout must be a number")
        XCTAssertEqual(rejection(["rejectEmptyPage": "no"]), "rejectEmptyPage must be a boolean")
        XCTAssertEqual(rejection(["rejectEmptyPage": 1]), "rejectEmptyPage must be a boolean")
        XCTAssertEqual(rejection(["loader": "spinner"]), "loader must be false or an object")
        XCTAssertEqual(rejection(["loader": ["size": "big"] as [String: Any]]), "loader.size must be a number")
        XCTAssertEqual(rejection(["loader": ["size": 0] as [String: Any]]), "loader.size must be a positive number")
        XCTAssertEqual(rejection(["loader": ["image": 3] as [String: Any]]), "loader.image must be a string")
    }

    func testParsesCssOrderColors() throws {
        XCTAssertEqual(try PrintSettings.parseColor("#336699"),
                       PrintSettings.Color(red: 0x33 / 255.0, green: 0x66 / 255.0, blue: 0x99 / 255.0, alpha: 1))
        XCTAssertEqual(try PrintSettings.parseColor("#00FF0000"), PrintSettings.Color(red: 0, green: 1, blue: 0, alpha: 0))
    }

    func testRejectsMalformedColors() {
        for color in ["336699", "#36A", "#3366999", "#33669G", "rgb(0,0,0)"] {
            XCTAssertEqual(rejection(["loader": ["backdropColor": color] as [String: Any]]),
                           "loader.backdropColor must be #RRGGBB or #RRGGBBAA", color)
        }
    }

    func testLoaderImageStaysInsideTheWebAssets() throws {
        XCTAssertEqual(try PrintSettings.assetPath("./img/a.png"), "img/a.png")
        XCTAssertEqual(try PrintSettings.assetPath("//img/a.png"), "img/a.png")
        XCTAssertNil(try PrintSettings.assetPath("   "))
        for path in ["../secret.png", "img/../../x.png", "https://example.com/a.png", "img\\a.png"] {
            XCTAssertThrowsError(try PrintSettings.assetPath(path), path)
        }
    }

    func testUrlMustBeHttpOrHttps() throws {
        XCTAssertEqual(try PrintSettings.url(["url": "https://example.com/r?id=1"]).absoluteString, "https://example.com/r?id=1")
        XCTAssertEqual(try PrintSettings.url(["url": "http://localhost:8080/"]).absoluteString, "http://localhost:8080/")
        let invalid: [Any?] = [nil, "", "file:///sdcard/a.html", "javascript:alert(1)", "example.com", "https://", 42]
        for url in invalid {
            var options: [String: Any] = [:]
            options["url"] = url
            XCTAssertThrowsError(try PrintSettings.url(options)) { error in
                XCTAssertEqual((error as? InvalidOptionError)?.message, "url must be an http or https URL")
            }
        }
    }

    func testBaseUrlIsOptionalButMustBeHttp() throws {
        XCTAssertNil(try PrintSettings.baseUrl([:]))
        XCTAssertEqual(try PrintSettings.baseUrl(["baseUrl": "https://cdn.example.com/"])?.absoluteString, "https://cdn.example.com/")
        XCTAssertThrowsError(try PrintSettings.baseUrl(["baseUrl": "file:///a/"]))
    }

    func testHtmlMustBeANonEmptyString() throws {
        XCTAssertEqual(try PrintSettings.html(["html": "<p>Hi</p>"]), "<p>Hi</p>")
        XCTAssertThrowsError(try PrintSettings.html([:]))
        XCTAssertThrowsError(try PrintSettings.html(["html": ""]))
        XCTAssertThrowsError(try PrintSettings.html(["html": 5]))
    }

    func testHeadersMustBeStrings() throws {
        let headers = try PrintSettings.headers(["headers": ["Authorization": "Bearer t", "Accept-Language": "ar"] as [String: Any]])
        XCTAssertEqual(headers, ["Authorization": "Bearer t", "Accept-Language": "ar"])
        XCTAssertTrue(try PrintSettings.headers([:]).isEmpty)
        XCTAssertThrowsError(try PrintSettings.headers(["headers": ["X-Count": 3] as [String: Any]]))
        XCTAssertThrowsError(try PrintSettings.headers(["headers": "a=b"]))
    }

    func testHugeTimeoutsAreCappedInsteadOfOverflowing() throws {
        let settings = try PrintSettings.parse(["timeout": 1e20, "imageTimeout": 5e12])
        XCTAssertEqual(settings.timeoutMs, Int(Int32.max))
        XCTAssertEqual(settings.imageTimeoutMs, Int(Int32.max))
        XCTAssertEqual(try PrintSettings.parse(["timeout": 2_147_483_647]).timeoutMs, 2_147_483_647)
    }

    func testSameOriginComparesSchemeHostAndPort() {
        func origin(_ first: String, _ second: String) -> Bool {
            PrintSettings.sameOrigin(URL(string: first), URL(string: second))
        }
        XCTAssertTrue(origin("https://api.example.com/a", "https://API.example.com:443/b.pdf?x=1"))
        XCTAssertTrue(origin("http://example.com/a", "http://example.com:80/b"))
        XCTAssertFalse(origin("https://api.example.com/a", "https://files.example.com/a.pdf"))
        XCTAssertFalse(origin("https://example.com/a", "http://example.com/a"))
        XCTAssertFalse(origin("https://example.com/a", "https://example.com:8443/a"))
        XCTAssertFalse(PrintSettings.sameOrigin(nil, URL(string: "https://example.com/a")))
    }
}
