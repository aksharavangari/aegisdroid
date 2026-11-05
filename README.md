# 🛡️ AegisDroid – Android Privacy & Debloating Toolkit

AegisDroid is an Android privacy and debloating project designed to help users explore installed applications, review permissions, identify known advertising and analytics SDK indicators, and manage selected packages using ADB.

## 🔗 Project Links

- **Repository:** [AegisDroid – GitLab](https://code.swecha.org/akshara.vangari/aegisdroid)
- **Demo Video:** [Watch AegisDroid Demo](https://drive.google.com/file/d/1rojgmrZMw5J8i3_a41g0u-1Ik9oDUWIc/view?usp=sharing)
- **Download APK:** Add APK download link here.

## ✨ Features

**Android Application**
- Custom Android launcher interface.
- Installed apps listing, search and filtering.
- Privacy dashboard and permission overview.
- Import and view security scan reports.
- Device RAM and storage information.
- Performance snapshot comparison.
- English, Telugu and Hindi language resources.

**Python ADB Toolkit**
- Android package scanning and classification.
- Static SDK signature analysis.
- Safe, confirmed package disabling and restoration.
- Package metadata snapshots.
- RAM, storage and app launch-time measurements.

## 🏗️ Project Architecture

```text
AegisDroid/
├── config/                  # Package intelligence and rules
├── src/aegisdroid/
│   ├── backup/              # Package state and metadata
│   ├── benchmark/           # Performance measurements
│   ├── debloater/           # Package management
│   └── main.py              # Python CLI
├── launcher/android/        # Android application (Kotlin)
├── tests/                   # Automated tests
├── docs/                    # Project documentation
└── README.md
```

## 🛠️ Technologies Used

- Kotlin
- Android SDK
- Python
- ADB (Android Debug Bridge)
- JSON
- Gradle

## 🚀 Getting Started

**Clone the repository**

```bash
git clone https://code.swecha.org/akshara.vangari/aegisdroid.git
cd aegisdroid
```

**Install Python dependencies**

```bash
uv sync
```

**Build the Android application**

```bash
cd launcher/android
./gradlew assembleDebug
```

## 🎥 Demo

[Watch the AegisDroid Demo Video](https://drive.google.com/file/d/1rojgmrZMw5J8i3_a41g0u-1Ik9oDUWIc/view?usp=sharing)

## 👩‍💻 Author

**Akshara Vangari**