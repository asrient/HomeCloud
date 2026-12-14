import os from "os";
import { WebcInterface } from "shared/webcInterface";
import { filterLocalIps } from "shared/utils";

export default abstract class NodeWebcInterface extends WebcInterface {
    protected override async getLocalAddresses(): Promise<string[]> {
        const addresses: string[] = [];
        const interfaces = os.networkInterfaces();
        for (const ifaceName of Object.keys(interfaces)) {
            const iface = interfaces[ifaceName];
            if (!iface) continue;
            for (const addrInfo of iface) {
                if (addrInfo.family === 'IPv4' && !addrInfo.internal) {
                    addresses.push(addrInfo.address);
                }
            }
        }
        return filterLocalIps(addresses);
    }
}
