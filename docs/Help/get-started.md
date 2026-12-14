# Get Started with HomeCloud

This guide walks you through installing HomeCloud, setting up your account, and connecting your devices.

## Install

### Desktop (macOS, Windows)

Go to the [Downloads page](https://asrient.com/homecloud/download) and install the app for your platform, available for macOS, Windows. Linux coming soon.

### Mobile (Android, iOS)

Download from Google Play or the App Store - [downloads page](https://asrient.com/homecloud/download).

### Server

[Server Setup](Help/server-setup) - Self-host a HomeCloud Server.

## Create Your Account

HomeCloud requires an account for secure device linking and pairing. It's free and easy to create your account with just your email.

You can skip login if you want, but an account is needed for device pairing.

## Add More Devices

To connect another device, install HomeCloud on your new device and **sign in with the same email**. The new device will automatically appear under "My Devices" on all your devices.

## Staying Connected

### On the Same Network (Home/Office WiFi)

When your devices are on the same WiFi network, Web Connect uses the account server to exchange their local addresses and establish a direct UDP connection. Both devices must be signed in and online, even on the same network. Once connected, your data travels directly over your local network, not through the server.

On iOS, you may see a prompt asking to allow HomeCloud to find devices on your local network, tap **Allow**.

### On Different Networks (Remote)

When your devices are on different networks (for example, your phone on mobile data and your laptop at home), HomeCloud connects them directly over the internet using peer-to-peer networking. Your actual data always travels **directly between your devices** and never passes through or stored on any server.

Remote connections happen automatically in the background. As long as both devices are online and signed into the same account.

## What You Can Do Next

Once your devices are connected, you can:

- **Browse files** on any connected device - open, download, or transfer them.
- **View photos** from your phone's gallery on your PC.
- **Control media playback** - play, pause, skip, and adjust volume on your desktop from your phone.
- **Share your clipboard** - copy on one device, paste on another.
- **Send files and links** - instantly share content between devices with no size limits.

## FAQ

**Devices not finding each other on the same WiFi?**
- Make sure both devices are on the same network.
- On iOS, check that local network permission is granted (Settings → HomeCloud → Local Network).
- Make sure both devices are signed in and online.
- Check that your router allows direct UDP traffic between devices.
- Try restarting the app on both devices.

**OTP email not arriving?**
- Check your spam/junk folder.
- Make sure you entered the correct email address.
- Wait a minute and try again — there may be a short delay.

**Is it safe to use HomeCloud on public WiFi (coffee shops, hotels, airports)?**

Yes. All communication between your devices is end-to-end encrypted. This means even if someone on the same network intercepts the traffic, they cannot read your data. The encryption keys never leave your device and are not shared with our servers or anyone else. HomeCloud is designed to be safe on any network.
