class Dummy {
    public static void main(String[] args) throws InterruptedException {
        System.out.println("PID: " + ProcessHandle.current().pid());
        Thread.sleep(300000);
    }
}
