import NodeWebcInterface from "nodeShared/webcInterface";
import { DatagramCompat } from "shared/compat";
import { createBestDatagram } from "../dgramCompat";

export default class DesktopWebcInterface extends NodeWebcInterface {
    createDatagramSocket(): DatagramCompat {
        return createBestDatagram();
    }
}
